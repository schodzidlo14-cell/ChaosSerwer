package net.minestom.demo;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.component.DataComponents;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.avatar.MannequinMeta;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.network.player.ResolvableProfile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class NpcHologramManager {

    private static final TextColor ACCENT_AMBER = TextColor.color(0xF59E0B);
    private static final TextColor ACCENT_ORANGE = TextColor.color(0xEA580C);
    private static final TextColor SOFT_CORAL = TextColor.color(0xF87171);
    private static final TextColor TEXT_PRIMARY = TextColor.color(0xF8FAFC);
    private static final TextColor TEXT_MUTED = TextColor.color(0x94A3B8);

    private static final class NpcEntry {
        final String name;
        Pos pos;
        String skinName;
        List<String> lines;
        String clickCommand;
        LivingEntity entity;

        NpcEntry(String name, Pos pos, String skinName, List<String> lines, String clickCommand) {
            this.name = name;
            this.pos = pos;
            this.skinName = skinName;
            this.lines = new ArrayList<>(lines);
            this.clickCommand = clickCommand;
        }
    }

    private static final class HologramEntry {
        final String name;
        Pos pos;
        List<String> lines;
        final List<Entity> lineEntities = new ArrayList<>();

        HologramEntry(String name, Pos pos, List<String> lines) {
            this.name = name;
            this.pos = pos;
            this.lines = new ArrayList<>(lines);
        }
    }

    private final InstanceContainer instance;
    private final PermissionManager permissions;
    private final Path npcsFile;
    private final Path hologramsFile;

    private final Map<String, NpcEntry> npcs = new ConcurrentHashMap<>();
    private final Map<String, HologramEntry> holograms = new ConcurrentHashMap<>();
    private final Map<UUID, NpcEntry> entityToNpc = new ConcurrentHashMap<>();
    private final Map<UUID, HologramEntry> entityToHologram = new ConcurrentHashMap<>();

    public NpcHologramManager(InstanceContainer instance, PermissionManager permissions, Path npcsFile, Path hologramsFile) {
        this.instance = instance;
        this.permissions = permissions;
        this.npcsFile = npcsFile;
        this.hologramsFile = hologramsFile;
    }

    public void loadAndSpawnAll() {
        loadNpcs();
        loadHolograms();
        for (NpcEntry npc : npcs.values()) {
            spawnNpcEntity(npc);
        }
        for (HologramEntry holo : holograms.values()) {
            spawnHologramEntities(holo);
        }
    }

    public void registerEvents(GlobalEventHandler events) {
        events.addListener(PlayerEntityInteractEvent.class, event -> {
            UUID targetId = event.getTarget().getUuid();
            NpcEntry npc = entityToNpc.get(targetId);
            if (npc != null) {
                triggerNpcClick(event.getPlayer(), npc);
            }
        });

        events.addListener(EntityAttackEvent.class, event -> {
            if (!(event.getEntity() instanceof Player player)) {
                return;
            }
            Entity target = event.getTarget();
            UUID targetId = target.getUuid();

            NpcEntry npc = entityToNpc.get(targetId);
            if (npc != null) {
                target.setVelocity(Vec.ZERO);
                triggerNpcClick(player, npc);
                return;
            }
            if (entityToHologram.containsKey(targetId)) {
                target.setVelocity(Vec.ZERO);
            }
        });
    }

    private void triggerNpcClick(Player player, NpcEntry npc) {
        if (npc.clickCommand == null || npc.clickCommand.isBlank()) {
            return;
        }

        String raw = npc.clickCommand.trim();
        boolean runAsAdminConsole = raw.startsWith("#");
        if (runAsAdminConsole) {
            raw = raw.substring(1).trim();
        }
        if (raw.startsWith("/")) {
            raw = raw.substring(1).trim();
        }
        if (raw.isEmpty()) {
            return;
        }

        String cmd = raw.replace("{player}", player.getUsername());
        if (runAsAdminConsole) {
            MinecraftServer.getCommandManager().execute(
                    MinecraftServer.getCommandManager().getConsoleSender(),
                    cmd
            );
        } else {
            MinecraftServer.getCommandManager().execute(player, cmd);
        }
    }

    public void registerCommands() {
        registerNpcCommand();
        registerHoloCommand();
    }

private void registerNpcCommand() {
        var cmdManager = MinecraftServer.getCommandManager();
        var subArg = ArgumentType.String("sub").setSuggestionCallback((sender, ctx, suggestion) -> {
            for (String opt : List.of("create", "delete", "movehere", "skin", "lines", "cmd", "list")) {
                suggestion.addEntry(new net.minestom.server.command.builder.suggestion.SuggestionEntry(opt));
            }
        });
        var nameArg = ArgumentType.String("name").setSuggestionCallback((sender, ctx, suggestion) -> {
            String sub = ctx.getRaw("sub");
            if (sub != null && !"create".equalsIgnoreCase(sub)) {
                for (String npcName : npcs.keySet()) {
                    suggestion.addEntry(new net.minestom.server.command.builder.suggestion.SuggestionEntry(npcName));
                }
            } else {
                suggestion.addEntry(new net.minestom.server.command.builder.suggestion.SuggestionEntry("nazwa_npc"));
            }
        });
        var restArg = ArgumentType.StringArray("rest").setSuggestionCallback((sender, ctx, suggestion) -> {
            String sub = ctx.getRaw("sub");
            if ("create".equalsIgnoreCase(sub) || "skin".equalsIgnoreCase(sub)) {
                suggestion.addEntry(new net.minestom.server.command.builder.suggestion.SuggestionEntry("NickSkina"));
            } else if ("lines".equalsIgnoreCase(sub)) {
                suggestion.addEntry(new net.minestom.server.command.builder.suggestion.SuggestionEntry("&6&lNPC|&7Kliknij mnie"));
            } else if ("cmd".equalsIgnoreCase(sub)) {
                suggestion.addEntry(new net.minestom.server.command.builder.suggestion.SuggestionEntry("spawn"));
                suggestion.addEntry(new net.minestom.server.command.builder.suggestion.SuggestionEntry("none"));
            }
        });

        Command npcCmd = new Command("npc", "znpc", "znpcs");
        npcCmd.setDefaultExecutor((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.npc.admin")) {
                deny(player, "server.npc.admin");
                return;
            }
            sender.sendMessage(Component.text("• ", ACCENT_AMBER)
                    .append(Component.text("NPC: ", TEXT_PRIMARY, TextDecoration.BOLD))
                    .append(Component.text("create, delete, movehere, skin, lines, cmd, list", TEXT_MUTED)));
        });

        npcCmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.npc.admin")) {
                deny(player, "server.npc.admin");
                return;
            }
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            if ("list".equals(sub)) {
                if (npcs.isEmpty()) {
                    player.sendMessage(Component.text("• ", TEXT_MUTED).append(Component.text("Brak zapisanych NPC.", TEXT_MUTED)));
                    return;
                }
                player.sendMessage(Component.text("• ", ACCENT_AMBER)
                        .append(Component.text("NPC: ", TEXT_PRIMARY))
                        .append(Component.text(String.join(", ", npcs.keySet().stream().sorted().toList()), ACCENT_AMBER)));
            }
        }, subArg);

        npcCmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.npc.admin")) {
                deny(player, "server.npc.admin");
                return;
            }
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String name = ctx.get(nameArg).toLowerCase(Locale.ROOT);

            switch (sub) {
                case "create" -> {
                    if (npcs.containsKey(name)) {
                        player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("NPC o nazwie " + name + " już istnieje.", TEXT_PRIMARY)));
                        return;
                    }
                    NpcEntry entry = new NpcEntry(name, player.getPosition(), player.getUsername(), List.of("&6&l" + name.toUpperCase(Locale.ROOT)), "");
                    npcs.put(name, entry);
                    spawnNpcEntity(entry);
                    saveNpcs();
                    player.sendMessage(Component.text("• ", ACCENT_AMBER)
                            .append(Component.text("Utworzono NPC ", TEXT_PRIMARY))
                            .append(Component.text(name, ACCENT_AMBER, TextDecoration.BOLD)));
                }
                case "delete", "remove" -> {
                    NpcEntry removed = npcs.remove(name);
                    if (removed == null) {
                        player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Nie znaleziono NPC " + name, TEXT_PRIMARY)));
                        return;
                    }
                    despawnNpc(removed);
                    saveNpcs();
                    player.sendMessage(Component.text("• ", TEXT_MUTED)
                            .append(Component.text("Usunięto NPC ", TEXT_PRIMARY))
                            .append(Component.text(name, ACCENT_ORANGE)));
                }
                case "movehere" -> {
                    NpcEntry entry = npcs.get(name);
                    if (entry == null) {
                        player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Nie znaleziono NPC " + name, TEXT_PRIMARY)));
                        return;
                    }
                    entry.pos = player.getPosition();
                    despawnNpc(entry);
                    spawnNpcEntity(entry);
                    saveNpcs();
                    player.sendMessage(Component.text("• ", ACCENT_AMBER)
                            .append(Component.text("Przeniesiono NPC ", TEXT_PRIMARY))
                            .append(Component.text(name, ACCENT_AMBER, TextDecoration.BOLD)));
                }
                default -> player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Nieznana podkomenda NPC.", TEXT_PRIMARY)));
            }
        }, subArg, nameArg);

        npcCmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.npc.admin")) {
                deny(player, "server.npc.admin");
                return;
            }
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String name = ctx.get(nameArg).toLowerCase(Locale.ROOT);
            String joined = String.join(" ", ctx.get(restArg));

            NpcEntry entry = npcs.get(name);
            if (entry == null && !"create".equals(sub)) {
                player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Nie znaleziono NPC " + name, TEXT_PRIMARY)));
                return;
            }

            switch (sub) {
                case "create" -> {
                    if (npcs.containsKey(name)) {
                        player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("NPC o nazwie " + name + " już istnieje.", TEXT_PRIMARY)));
                        return;
                    }
                    NpcEntry created = new NpcEntry(name, player.getPosition(), joined.trim(), List.of("&6&l" + name.toUpperCase(Locale.ROOT)), "");
                    npcs.put(name, created);
                    spawnNpcEntity(created);
                    saveNpcs();
                    player.sendMessage(Component.text("• ", ACCENT_AMBER)
                            .append(Component.text("Utworzono NPC ", TEXT_PRIMARY))
                            .append(Component.text(name, ACCENT_AMBER, TextDecoration.BOLD)));
                }
                case "skin" -> {
                    entry.skinName = joined.trim();
                    despawnNpc(entry);
                    spawnNpcEntity(entry);
                    saveNpcs();
                    player.sendMessage(Component.text("• ", ACCENT_AMBER)
                            .append(Component.text("Zmieniono skin NPC ", TEXT_PRIMARY))
                            .append(Component.text(name, ACCENT_AMBER)));
                }
                case "lines" -> {
                    List<String> split = Arrays.stream(joined.split("\\|"))
                            .map(String::trim)
                            .filter(s -> !s.isEmpty())
                            .toList();
                    if (!split.isEmpty()) {
                        entry.lines = new ArrayList<>(split);
                        despawnNpc(entry);
                        spawnNpcEntity(entry);
                        saveNpcs();
                        player.sendMessage(Component.text("• ", ACCENT_AMBER)
                                .append(Component.text("Zaktualizowano tekst NPC ", TEXT_PRIMARY))
                                .append(Component.text(name, ACCENT_AMBER)));
                    }
                }
                case "cmd" -> {
                    entry.clickCommand = "none".equalsIgnoreCase(joined.trim()) ? "" : joined.trim();
                    saveNpcs();
                    player.sendMessage(Component.text("• ", ACCENT_AMBER)
                            .append(Component.text("Ustawiono akcję kliknięcia dla ", TEXT_PRIMARY))
                            .append(Component.text(name, ACCENT_AMBER)));
                }
                default -> player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Nieznana opcja NPC.", TEXT_PRIMARY)));
            }
        }, subArg, nameArg, restArg);

        cmdManager.register(npcCmd);
    }

private void registerHoloCommand() {
        var cmdManager = MinecraftServer.getCommandManager();

        var subArg = ArgumentType.String("sub").setSuggestionCallback((sender, ctx, suggestion) -> {
            for (String opt : List.of("create", "delete", "movehere", "setline", "addline", "list")) {
                suggestion.addEntry(new SuggestionEntry(opt));
            }
        });

        var nameArg = ArgumentType.String("name").setSuggestionCallback((sender, ctx, suggestion) -> {
            String sub = ctx.getRaw("sub");
            if (sub != null && !"create".equalsIgnoreCase(sub)) {
                for (String holoName : holograms.keySet()) {
                    suggestion.addEntry(new SuggestionEntry(holoName));
                }
            } else {
                suggestion.addEntry(new SuggestionEntry("nazwa_holo"));
            }
        });

        var lineIdxArg = ArgumentType.Integer("line").setSuggestionCallback((sender, ctx, suggestion) -> {
            suggestion.addEntry(new SuggestionEntry("1"));
            suggestion.addEntry(new SuggestionEntry("2"));
        });

        var textArg = ArgumentType.String("text").setSuggestionCallback((sender, ctx, suggestion) ->
                suggestion.addEntry(new SuggestionEntry("&6&lCHAOSS.MC|&7Witaj!")));

        var restArg = ArgumentType.StringArray("rest").setSuggestionCallback((sender, ctx, suggestion) ->
                suggestion.addEntry(new SuggestionEntry("&6&lCHAOSS.MC|&7Witaj!")));

        Command holoCmd = new Command("holo", "hologram", "holograms");
        holoCmd.setDefaultExecutor((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.holo.admin")) {
                deny(player, "server.holo.admin");
                return;
            }
            sender.sendMessage(Component.text("• ", ACCENT_AMBER)
                    .append(Component.text("Holo: ", TEXT_PRIMARY, TextDecoration.BOLD))
                    .append(Component.text("create, delete, movehere, setline, addline, list", TEXT_MUTED)));
        });

        // /holo list
        holoCmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.holo.admin")) {
                deny(player, "server.holo.admin");
                return;
            }
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            if ("list".equals(sub)) {
                if (holograms.isEmpty()) {
                    player.sendMessage(Component.text("• ", TEXT_MUTED).append(Component.text("Brak hologramów.", TEXT_MUTED)));
                    return;
                }
                player.sendMessage(Component.text("• ", ACCENT_AMBER)
                        .append(Component.text("Hologramy: ", TEXT_PRIMARY))
                        .append(Component.text(String.join(", ", holograms.keySet().stream().sorted().toList()), ACCENT_AMBER)));
            } else {
                player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Użycie: /holo <create|delete|movehere|setline|addline|list>", TEXT_PRIMARY)));
            }
        }, subArg);

        // /holo create <name> | /holo delete <name> | /holo movehere <name>
        holoCmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.holo.admin")) {
                deny(player, "server.holo.admin");
                return;
            }
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String name = ctx.get(nameArg).toLowerCase(Locale.ROOT);

            switch (sub) {
                case "create" -> createHoloInternal(player, name, "&6&l" + name.toUpperCase(Locale.ROOT));
                case "delete", "remove" -> deleteHoloInternal(player, name);
                case "movehere" -> moveHoloInternal(player, name);
                default -> player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Nieznana opcja: " + sub, TEXT_PRIMARY)));
            }
        }, subArg, nameArg);

        // /holo create <name> <text> | /holo addline <name> <text>
        holoCmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.holo.admin")) {
                deny(player, "server.holo.admin");
                return;
            }
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String name = ctx.get(nameArg).toLowerCase(Locale.ROOT);
            String rawText = ctx.get(textArg);

            if ("create".equals(sub)) {
                createHoloInternal(player, name, rawText);
            } else if ("addline".equals(sub)) {
                addHoloLineInternal(player, name, rawText);
            } else {
                player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Niepoprawna składnia dla " + sub, TEXT_PRIMARY)));
            }
        }, subArg, nameArg, textArg);

        // /holo create <name> <wielo-wyrazowy tekst...> | /holo addline <name> <wielo-wyrazowy tekst...>
        holoCmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.holo.admin")) {
                deny(player, "server.holo.admin");
                return;
            }
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String name = ctx.get(nameArg).toLowerCase(Locale.ROOT);
            String joined = String.join(" ", ctx.get(restArg));

            if ("create".equals(sub)) {
                createHoloInternal(player, name, joined);
            } else if ("addline".equals(sub)) {
                addHoloLineInternal(player, name, joined);
            } else {
                player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Niepoprawna składnia dla " + sub, TEXT_PRIMARY)));
            }
        }, subArg, nameArg, restArg);

        // /holo setline <name> <line> <wielo-wyrazowy tekst...>
        holoCmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            if (!permissions.hasPermission(player, "server.holo.admin")) {
                deny(player, "server.holo.admin");
                return;
            }
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String name = ctx.get(nameArg).toLowerCase(Locale.ROOT);
            int idx = ctx.get(lineIdxArg) - 1;
            String text = String.join(" ", ctx.get(restArg));

            if ("setline".equals(sub)) {
                setHoloLineInternal(player, name, idx, text);
            }
        }, subArg, nameArg, lineIdxArg, restArg);

        cmdManager.register(holoCmd);
    }

    private void createHoloInternal(Player player, String name, String rawText) {
        if (holograms.containsKey(name)) {
            player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Hologram " + name + " już istnieje.", TEXT_PRIMARY)));
            return;
        }
        List<String> lines = Arrays.stream(rawText.split("\\|"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        if (lines.isEmpty()) {
            lines = List.of("&6&l" + name.toUpperCase(Locale.ROOT));
        }
        HologramEntry entry = new HologramEntry(name, player.getPosition(), lines);
        holograms.put(name, entry);
        spawnHologramEntities(entry);
        saveHolograms();
        player.sendMessage(Component.text("• ", ACCENT_AMBER)
                .append(Component.text("Utworzono hologram ", TEXT_PRIMARY))
                .append(Component.text(name, ACCENT_AMBER, TextDecoration.BOLD)));
    }

    private void deleteHoloInternal(Player player, String name) {
        HologramEntry removed = holograms.remove(name);
        if (removed == null) {
            player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Nie znaleziono hologramu " + name, TEXT_PRIMARY)));
            return;
        }
        despawnHologram(removed);
        saveHolograms();
        player.sendMessage(Component.text("• ", TEXT_MUTED)
                .append(Component.text("Usunięto hologram ", TEXT_PRIMARY))
                .append(Component.text(name, ACCENT_ORANGE)));
    }

    private void moveHoloInternal(Player player, String name) {
        HologramEntry entry = holograms.get(name);
        if (entry == null) {
            player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Nie znaleziono hologramu " + name, TEXT_PRIMARY)));
            return;
        }
        entry.pos = player.getPosition();
        despawnHologram(entry);
        spawnHologramEntities(entry);
        saveHolograms();
        player.sendMessage(Component.text("• ", ACCENT_AMBER)
                .append(Component.text("Przesunięto hologram ", TEXT_PRIMARY))
                .append(Component.text(name, ACCENT_AMBER)));
    }

    private void addHoloLineInternal(Player player, String name, String rawText) {
        HologramEntry entry = holograms.get(name);
        if (entry == null) {
            player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Nie znaleziono hologramu " + name, TEXT_PRIMARY)));
            return;
        }
        entry.lines.add(rawText);
        despawnHologram(entry);
        spawnHologramEntities(entry);
        saveHolograms();
        player.sendMessage(Component.text("• ", ACCENT_AMBER)
                .append(Component.text("Dodano linijkę do ", TEXT_PRIMARY))
                .append(Component.text(name, ACCENT_AMBER)));
    }

    private void setHoloLineInternal(Player player, String name, int idx, String text) {
        HologramEntry entry = holograms.get(name);
        if (entry == null) {
            player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Nie znaleziono hologramu " + name, TEXT_PRIMARY)));
            return;
        }
        if (idx < 0 || idx >= entry.lines.size()) {
            player.sendMessage(Component.text("• ", SOFT_CORAL).append(Component.text("Niepoprawny numer linijki.", TEXT_PRIMARY)));
            return;
        }
        entry.lines.set(idx, text);
        despawnHologram(entry);
        spawnHologramEntities(entry);
        saveHolograms();
        player.sendMessage(Component.text("• ", ACCENT_AMBER)
                .append(Component.text("Zmieniono linijkę w ", TEXT_PRIMARY))
                .append(Component.text(name, ACCENT_AMBER)));
    }

    private void spawnNpcEntity(NpcEntry entry) {
        LivingEntity npc = new LivingEntity(EntityType.MANNEQUIN);
        npc.setNoGravity(true);
        npc.setInvulnerable(true);
        npc.setVelocity(Vec.ZERO);
        MannequinMeta meta = (MannequinMeta) npc.getEntityMeta();
        meta.setImmovable(true);
        meta.setCustomNameVisible(true);
        meta.setDescription(Component.empty());

        String labelText = entry.lines.isEmpty() ? entry.name : String.join("\n", entry.lines);
        npc.set(DataComponents.CUSTOM_NAME, formatText(labelText));

        if (entry.skinName != null && !entry.skinName.isBlank()) {
            ResolvableProfile profile = new ResolvableProfile(new ResolvableProfile.Partial(entry.skinName, null, List.of()));
            meta.setProfile(profile);
        }

        npc.setInstance(instance, entry.pos);
        entry.entity = npc;
        entityToNpc.put(npc.getUuid(), entry);
    }

    private void despawnNpc(NpcEntry entry) {
        if (entry.entity != null) {
            entityToNpc.remove(entry.entity.getUuid());
            entry.entity.remove();
            entry.entity = null;
        }
    }

    private void spawnHologramEntities(HologramEntry entry) {
        despawnHologram(entry);
        double step = 0.28;
        double startY = entry.pos.y() + ((entry.lines.size() - 1) * step);

        for (int i = 0; i < entry.lines.size(); i++) {
            LivingEntity holoLine = new LivingEntity(EntityType.ARMOR_STAND);
            holoLine.setInvisible(true);
            holoLine.setCustomNameVisible(true);
            holoLine.setNoGravity(true);
            holoLine.setInvulnerable(true);
            holoLine.setVelocity(Vec.ZERO);
            entityToHologram.put(holoLine.getUuid(), entry);
            holoLine.set(DataComponents.CUSTOM_NAME, formatText(entry.lines.get(i)));
            holoLine.setInstance(instance, new Pos(entry.pos.x(), startY - (i * step), entry.pos.z(), entry.pos.yaw(), entry.pos.pitch()));

            entry.lineEntities.add(holoLine);
        }
    }

    private void despawnHologram(HologramEntry entry) {
        for (Entity e : entry.lineEntities) {
            entityToHologram.remove(e.getUuid());
            e.remove();
        }
        entry.lineEntities.clear();
    }

    private Component formatText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        Component result = Component.empty();
        TextColor currentColor = NamedTextColor.WHITE;
        boolean bold = false;
        boolean italic = false;

        StringBuilder buffer = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c == '&' || c == '§') && i + 1 < raw.length()) {
                // Obsługa hex RGB: &#RRGGBB
                if (raw.charAt(i + 1) == '#' && i + 7 < raw.length()) {
                    String hex = raw.substring(i + 2, i + 8);
                    TextColor parsedHex = TextColor.fromHexString("#" + hex);
                    if (parsedHex != null) {
                        if (buffer.length() > 0) {
                            result = result.append(buildHoloPart(buffer, currentColor, bold, italic));
                        }
                        currentColor = parsedHex;
                        bold = false;
                        italic = false;
                        i += 7;
                        continue;
                    }
                }

                // Klasyczne kody &0-&f, &l, &o, &r
                char code = Character.toLowerCase(raw.charAt(i + 1));
                boolean handled = false;
                if (code == 'l') {
                    if (buffer.length() > 0) {
                        result = result.append(buildHoloPart(buffer, currentColor, bold, italic));
                    }
                    bold = true;
                    handled = true;
                } else if (code == 'o') {
                    if (buffer.length() > 0) {
                        result = result.append(buildHoloPart(buffer, currentColor, bold, italic));
                    }
                    italic = true;
                    handled = true;
                } else if (code == 'r') {
                    if (buffer.length() > 0) {
                        result = result.append(buildHoloPart(buffer, currentColor, bold, italic));
                    }
                    bold = false;
                    italic = false;
                    currentColor = NamedTextColor.WHITE;
                    handled = true;
                } else {
                    TextColor mapped = mapHoloColor(code);
                    if (mapped != null) {
                        if (buffer.length() > 0) {
                            result = result.append(buildHoloPart(buffer, currentColor, bold, italic));
                        }
                        currentColor = mapped;
                        bold = false;
                        italic = false;
                        handled = true;
                    }
                }

                if (handled) {
                    i++;
                    continue;
                }
            }
            buffer.append(c);
        }

        if (buffer.length() > 0) {
            result = result.append(buildHoloPart(buffer, currentColor, bold, italic));
        }
        return result;
    }

    private Component buildHoloPart(StringBuilder buffer, TextColor color, boolean bold, boolean italic) {
        Component part = Component.text(buffer.toString(), color);
        if (bold) part = part.decorate(TextDecoration.BOLD);
        if (italic) part = part.decorate(TextDecoration.ITALIC);
        buffer.setLength(0);
        return part;
    }

    private TextColor mapHoloColor(char code) {
        return switch (code) {
            case '0' -> NamedTextColor.BLACK;
            case '1' -> NamedTextColor.DARK_BLUE;
            case '2' -> NamedTextColor.DARK_GREEN;
            case '3' -> NamedTextColor.DARK_AQUA;
            case '4' -> NamedTextColor.DARK_RED;
            case '5' -> NamedTextColor.DARK_PURPLE;
            case '6' -> NamedTextColor.GOLD;
            case '7' -> NamedTextColor.GRAY;
            case '8' -> NamedTextColor.DARK_GRAY;
            case '9' -> NamedTextColor.BLUE;
            case 'a' -> NamedTextColor.GREEN;
            case 'b' -> NamedTextColor.AQUA;
            case 'c' -> NamedTextColor.RED;
            case 'd' -> NamedTextColor.LIGHT_PURPLE;
            case 'e' -> NamedTextColor.YELLOW;
            case 'f' -> NamedTextColor.WHITE;
            default -> null;
        };
    }

    private TextColor mapLegacyColor(char code) {
        return switch (code) {
            case '0' -> NamedTextColor.BLACK;
            case '1' -> NamedTextColor.DARK_BLUE;
            case '2' -> NamedTextColor.DARK_GREEN;
            case '3' -> NamedTextColor.DARK_AQUA;
            case '4' -> NamedTextColor.DARK_RED;
            case '5' -> NamedTextColor.DARK_PURPLE;
            case '6' -> ACCENT_AMBER;
            case '7' -> TEXT_MUTED;
            case '8' -> NamedTextColor.DARK_GRAY;
            case '9' -> NamedTextColor.BLUE;
            case 'a' -> NamedTextColor.GREEN;
            case 'b' -> NamedTextColor.AQUA;
            case 'c' -> SOFT_CORAL;
            case 'd' -> NamedTextColor.LIGHT_PURPLE;
            case 'e' -> NamedTextColor.YELLOW;
            case 'f' -> TEXT_PRIMARY;
            default -> null;
        };
    }

    private void deny(Player player, String perm) {
        player.sendMessage(Component.text("• ", SOFT_CORAL)
                .append(Component.text("Brak uprawnień ", TEXT_PRIMARY))
                .append(Component.text("(" + perm + ")", TEXT_MUTED)));
    }

    private void saveNpcs() {
        try {
            if (npcsFile.getParent() != null) Files.createDirectories(npcsFile.getParent());
            List<String> out = new ArrayList<>();
            for (NpcEntry e : npcs.values()) {
                String linesJoined = String.join("\\n", e.lines);
                String cmdSafe = e.clickCommand == null ? "" : e.clickCommand;
                out.add(e.name + ";" + e.pos.x() + ";" + e.pos.y() + ";" + e.pos.z() + ";" + e.pos.yaw() + ";" + e.pos.pitch()
                        + ";" + e.skinName + ";" + cmdSafe + ";" + linesJoined);
            }
            Files.write(npcsFile, out, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    private void loadNpcs() {
        npcs.clear();
        if (!Files.exists(npcsFile)) return;
        try {
            for (String line : Files.readAllLines(npcsFile, StandardCharsets.UTF_8)) {
                String[] p = line.split(";", 9);
                if (p.length >= 9) {
                    String name = p[0].toLowerCase(Locale.ROOT);
                    Pos pos = new Pos(
                            Double.parseDouble(p[1]),
                            Double.parseDouble(p[2]),
                            Double.parseDouble(p[3]),
                            Float.parseFloat(p[4]),
                            Float.parseFloat(p[5])
                    );
                    List<String> lines = Arrays.asList(p[8].split("\\\\n"));
                    npcs.put(name, new NpcEntry(name, pos, p[6], lines, p[7]));
                }
            }
        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    private void saveHolograms() {
        try {
            if (hologramsFile.getParent() != null) Files.createDirectories(hologramsFile.getParent());
            List<String> out = new ArrayList<>();
            for (HologramEntry e : holograms.values()) {
                String linesJoined = String.join("\\n", e.lines);
                out.add(e.name + ";" + e.pos.x() + ";" + e.pos.y() + ";" + e.pos.z() + ";" + e.pos.yaw() + ";" + e.pos.pitch()
                        + ";" + linesJoined);
            }
            Files.write(hologramsFile, out, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }

    private void loadHolograms() {
        holograms.clear();
        if (!Files.exists(hologramsFile)) return;
        try {
            for (String line : Files.readAllLines(hologramsFile, StandardCharsets.UTF_8)) {
                String[] p = line.split(";", 7);
                if (p.length >= 7) {
                    String name = p[0].toLowerCase(Locale.ROOT);
                    Pos pos = new Pos(
                            Double.parseDouble(p[1]),
                            Double.parseDouble(p[2]),
                            Double.parseDouble(p[3]),
                            Float.parseFloat(p[4]),
                            Float.parseFloat(p[5])
                    );
                    List<String> lines = Arrays.asList(p[6].split("\\\\n"));
                    holograms.put(name, new HologramEntry(name, pos, lines));
                }
            }
        } catch (Exception ex) {
            ex.printStackTrace();
        }
    }
}