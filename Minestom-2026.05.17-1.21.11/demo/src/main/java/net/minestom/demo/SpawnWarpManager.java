package net.minestom.demo;

import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.timer.Task;
import net.minestom.server.utils.time.TimeUnit;
import net.kyori.adventure.text.format.NamedTextColor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public final class SpawnWarpManager {

    private static final int COUNTDOWN_SECONDS = 5;

    private static final TextColor ACCENT_AMBER = TextColor.color(0xF59E0B);
    private static final TextColor ACCENT_ORANGE = TextColor.color(0xEA580C);
    private static final TextColor SOFT_CORAL = TextColor.color(0xF87171);
    private static final TextColor TEXT_PRIMARY = TextColor.color(0xF8FAFC);
    private static final TextColor TEXT_MUTED = TextColor.color(0x94A3B8);

    private static final Title.Times COUNTDOWN_TIMES = Title.Times.times(
            Duration.ZERO,
            Duration.ofMillis(1150),
            Duration.ofMillis(120)
    );

    private static final Title.Times RESULT_TIMES = Title.Times.times(
            Duration.ofMillis(80),
            Duration.ofMillis(850),
            Duration.ofMillis(220)
    );

    private record ActiveTeleport(Task task, Pos startPos) {}

    private final InstanceContainer mainInstance;
    private final PermissionManager permissions;
    private final Path spawnFile;
    private final Path warpsFile;

    private volatile Pos spawnPos = new Pos(0, 40, 0);
    private final Map<String, Pos> warps = new ConcurrentHashMap<>();
    private final Map<UUID, ActiveTeleport> activeTeleports = new ConcurrentHashMap<>();

    public SpawnWarpManager(InstanceContainer mainInstance, PermissionManager permissions, Path spawnFile, Path warpsFile) {
        this.mainInstance = mainInstance;
        this.permissions = permissions;
        this.spawnFile = spawnFile;
        this.warpsFile = warpsFile;
        loadSpawn();
        loadWarps();
    }

    public void teleportToSpawnInstant(Player player) {
        if (mainInstance == null || spawnPos == null) {
            player.sendMessage(Component.text("Spawn nie jest jeszcze ustawiony!", NamedTextColor.RED));
            return;
        }
        cancelTeleport(player.getUuid());
        if (player.getInstance() != mainInstance) {
            player.setInstance(mainInstance, spawnPos);
        } else {
            player.teleport(spawnPos);
        }
    }

    public void registerEvents(GlobalEventHandler events) {
        events.addListener(PlayerMoveEvent.class, event -> {
            Player player = event.getPlayer();
            ActiveTeleport active = activeTeleports.get(player.getUuid());
            if (active == null) {
                return;
            }
            Pos from = active.startPos();
            Pos to = event.getNewPosition();
            double distSq = Math.pow(to.x() - from.x(), 2)
                    + Math.pow(to.y() - from.y(), 2)
                    + Math.pow(to.z() - from.z(), 2);

            if (distSq > 0.04) {
                cancelTeleport(player.getUuid());
                player.playSound(Sound.sound(SoundEvent.ENTITY_VILLAGER_NO, Sound.Source.PLAYER, 0.85f, 0.95f));
                player.showTitle(Title.title(
                        Component.text("ANULOWANO", SOFT_CORAL, TextDecoration.BOLD),
                        Component.text("Poruszyłeś się", TEXT_MUTED),
                        RESULT_TIMES
                ));
            }
        });

        events.addListener(PlayerDisconnectEvent.class, event -> cancelTeleport(event.getPlayer().getUuid()));
    }

    public void registerCommands() {
        var cmdManager = MinecraftServer.getCommandManager();
        var nameArg = ArgumentType.String("name");

        Command setSpawnCmd = new Command("setspawn");
        setSpawnCmd.setDefaultExecutor((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.setspawn")) {
                deny(player, "server.setspawn");
                return;
            }
            spawnPos = player.getPosition();
            saveSpawn();
            player.playSound(Sound.sound(SoundEvent.ENTITY_EXPERIENCE_ORB_PICKUP, Sound.Source.PLAYER, 0.7f, 1.2f));
            player.sendMessage(Component.text("• ", ACCENT_AMBER)
                    .append(Component.text("Ustawiono spawn: ", TEXT_PRIMARY))
                    .append(Component.text(String.format("%.1f, %.1f, %.1f", spawnPos.x(), spawnPos.y(), spawnPos.z()), ACCENT_AMBER)));
        });

        Command spawnCmd = new Command("spawn");
        spawnCmd.setDefaultExecutor((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.spawn")) {
                deny(player, "server.spawn");
                return;
            }
            startCountdownTeleport(player, "SPAWN", spawnPos);
        });

        Command setWarpCmd = new Command("setwarp");
        setWarpCmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.setwarp")) {
                deny(player, "server.setwarp");
                return;
            }
            String key = ctx.get(nameArg).toLowerCase(Locale.ROOT);
            warps.put(key, player.getPosition());
            saveWarps();
            player.playSound(Sound.sound(SoundEvent.ENTITY_EXPERIENCE_ORB_PICKUP, Sound.Source.PLAYER, 0.7f, 1.2f));
            player.sendMessage(Component.text("• ", ACCENT_AMBER)
                    .append(Component.text("Zapisano warp ", TEXT_PRIMARY))
                    .append(Component.text(key, ACCENT_AMBER, TextDecoration.BOLD)));
        }, nameArg);

        Command delWarpCmd = new Command("delwarp");
        delWarpCmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.delwarp")) {
                deny(player, "server.delwarp");
                return;
            }
            String key = ctx.get(nameArg).toLowerCase(Locale.ROOT);
            if (warps.remove(key) != null) {
                saveWarps();
                player.playSound(Sound.sound(SoundEvent.UI_BUTTON_CLICK, Sound.Source.PLAYER, 0.6f, 0.85f));
                player.sendMessage(Component.text("• ", TEXT_MUTED)
                        .append(Component.text("Usunięto warp ", TEXT_PRIMARY))
                        .append(Component.text(key, ACCENT_ORANGE)));
            } else {
                player.sendMessage(Component.text("• ", SOFT_CORAL)
                        .append(Component.text("Nie znaleziono warpa ", TEXT_PRIMARY))
                        .append(Component.text(key, TEXT_MUTED)));
            }
        }, nameArg);

        Command warpsCmd = new Command("warps");
        warpsCmd.setDefaultExecutor((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.warps")) {
                deny(player, "server.warps");
                return;
            }
            if (warps.isEmpty()) {
                player.sendMessage(Component.text("• ", TEXT_MUTED)
                        .append(Component.text("Brak dostępnych warpów.", TEXT_MUTED)));
                return;
            }
            String list = String.join(", ", warps.keySet().stream().sorted().toList());
            player.sendMessage(Component.text("• ", ACCENT_AMBER)
                    .append(Component.text("Warpy: ", TEXT_PRIMARY))
                    .append(Component.text(list, ACCENT_AMBER)));
        });

        Command warpCmd = new Command("warp");
        warpCmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.warp")) {
                deny(player, "server.warp");
                return;
            }
            String key = ctx.get(nameArg).toLowerCase(Locale.ROOT);
            Pos dest = warps.get(key);
            if (dest == null) {
                player.sendMessage(Component.text("• ", SOFT_CORAL)
                        .append(Component.text("Nie znaleziono warpa ", TEXT_PRIMARY))
                        .append(Component.text(key, TEXT_MUTED)));
                return;
            }
            startCountdownTeleport(player, key.toUpperCase(Locale.ROOT), dest);
        }, nameArg);

        Command warpInstantCmd = new Command("warpinstant", "winstant");
        warpInstantCmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.warp.instant")) {
                deny(player, "server.warp.instant");
                return;
            }
            String key = ctx.get(nameArg).toLowerCase(Locale.ROOT);
            Pos dest = warps.get(key);
            if (dest == null) {
                player.sendMessage(Component.text("• ", SOFT_CORAL)
                        .append(Component.text("Nie znaleziono warpa ", TEXT_PRIMARY))
                        .append(Component.text(key, TEXT_MUTED)));
                return;
            }
            cancelTeleport(player.getUuid());
            teleportNow(player, key.toUpperCase(Locale.ROOT), dest);
        }, nameArg);

        cmdManager.register(setSpawnCmd);
        cmdManager.register(spawnCmd);
        cmdManager.register(setWarpCmd);
        cmdManager.register(delWarpCmd);
        cmdManager.register(warpsCmd);
        cmdManager.register(warpCmd);
        cmdManager.register(warpInstantCmd);
    }

    private void startCountdownTeleport(Player player, String placeName, Pos destination) {
        cancelTeleport(player.getUuid());

        Pos lockedPos = player.getPosition();
        AtomicInteger secondsLeft = new AtomicInteger(COUNTDOWN_SECONDS);

        showCountdownTitle(player, placeName, secondsLeft.get());
        playExpTick(player, secondsLeft.get());

        Task task = MinecraftServer.getSchedulerManager().buildTask(() -> {
            ActiveTeleport currentActive = activeTeleports.get(player.getUuid());
            if (currentActive == null || !player.isOnline()) {
                cancelTeleport(player.getUuid());
                return;
            }

            int nextSec = secondsLeft.decrementAndGet();
            if (nextSec > 0) {
                showCountdownTitle(player, placeName, nextSec);
                playExpTick(player, nextSec);
            } else {
                cancelTeleport(player.getUuid());
                teleportNow(player, placeName, destination);
            }
        }).repeat(20, TimeUnit.SERVER_TICK).delay(20, TimeUnit.SERVER_TICK).schedule();

        activeTeleports.put(player.getUuid(), new ActiveTeleport(task, lockedPos));
    }

    private void showCountdownTitle(Player player, String placeName, int sec) {
        int remainingSteps = Math.max(0, sec);
        int elapsedSteps = COUNTDOWN_SECONDS - remainingSteps;

        Component bar = Component.empty();
        for (int i = 0; i < COUNTDOWN_SECONDS; i++) {
            boolean done = i < elapsedSteps;
            bar = bar.append(Component.text(done ? "▪" : "▫", done ? ACCENT_AMBER : TEXT_MUTED));
            if (i < COUNTDOWN_SECONDS - 1) {
                bar = bar.append(Component.text(" ", TEXT_MUTED));
            }
        }

        Component title = Component.text(placeName, TEXT_PRIMARY);

        Component subtitle = Component.text("Teleportacja za ", TEXT_MUTED)
                .append(Component.text(sec + "s", sec <= 2 ? ACCENT_ORANGE : ACCENT_AMBER, TextDecoration.BOLD))
                .append(Component.text("  ", TEXT_MUTED))
                .append(bar);

        player.showTitle(Title.title(title, subtitle, COUNTDOWN_TIMES));
    }

    private void teleportNow(Player player, String placeName, Pos destination) {
        if (player.getInstance() != mainInstance) {
            player.setInstance(mainInstance, destination);
        } else {
            player.teleport(destination);
        }

        player.playSound(Sound.sound(SoundEvent.ENTITY_PLAYER_LEVELUP, Sound.Source.PLAYER, 0.7f, 1.15f));
        player.showTitle(Title.title(
                Component.text("PRZENIESIONO", ACCENT_AMBER, TextDecoration.BOLD),
                Component.text(placeName, TEXT_PRIMARY),
                RESULT_TIMES
        ));
    }

    private void playExpTick(Player player, int secLeft) {
        float pitch = secLeft <= 2 ? 1.25f : 0.95f;
        player.playSound(Sound.sound(SoundEvent.ENTITY_EXPERIENCE_ORB_PICKUP, Sound.Source.PLAYER, 0.5f, pitch));
    }

    private void cancelTeleport(UUID uuid) {
        ActiveTeleport active = activeTeleports.remove(uuid);
        if (active != null && active.task() != null) {
            active.task().cancel();
        }
    }

    private void deny(Player player, String perm) {
        player.playSound(Sound.sound(SoundEvent.ENTITY_VILLAGER_NO, Sound.Source.PLAYER, 0.7f, 1.0f));
        player.sendMessage(Component.text("• ", SOFT_CORAL)
                .append(Component.text("Brak uprawnień ", TEXT_PRIMARY))
                .append(Component.text("(" + perm + ")", TEXT_MUTED)));
    }

    private void saveSpawn() {
        try {
            if (spawnFile.getParent() != null) Files.createDirectories(spawnFile.getParent());
            String line = spawnPos.x() + ";" + spawnPos.y() + ";" + spawnPos.z() + ";" + spawnPos.yaw() + ";" + spawnPos.pitch();
            Files.writeString(spawnFile, line, StandardCharsets.UTF_8);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void loadSpawn() {
        if (!Files.exists(spawnFile)) return;
        try {
            String[] p = Files.readString(spawnFile, StandardCharsets.UTF_8).trim().split(";");
            if (p.length >= 5) {
                spawnPos = new Pos(
                        Double.parseDouble(p[0]),
                        Double.parseDouble(p[1]),
                        Double.parseDouble(p[2]),
                        Float.parseFloat(p[3]),
                        Float.parseFloat(p[4])
                );
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void saveWarps() {
        try {
            if (warpsFile.getParent() != null) Files.createDirectories(warpsFile.getParent());
            List<String> lines = new ArrayList<>();
            for (var e : warps.entrySet()) {
                Pos pos = e.getValue();
                lines.add(e.getKey() + ";" + pos.x() + ";" + pos.y() + ";" + pos.z() + ";" + pos.yaw() + ";" + pos.pitch());
            }
            Files.write(warpsFile, lines, StandardCharsets.UTF_8);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void loadWarps() {
        if (!Files.exists(warpsFile)) return;
        try {
            for (String line : Files.readAllLines(warpsFile, StandardCharsets.UTF_8)) {
                String[] p = line.split(";");
                if (p.length >= 6) {
                    warps.put(p[0].toLowerCase(Locale.ROOT), new Pos(
                            Double.parseDouble(p[1]),
                            Double.parseDouble(p[2]),
                            Double.parseDouble(p[3]),
                            Float.parseFloat(p[4]),
                            Float.parseFloat(p[5])
                    ));
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}