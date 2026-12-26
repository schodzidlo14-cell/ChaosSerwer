package net.minestom.demo;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import net.minestom.server.MinecraftServer;
import net.minestom.server.advancements.FrameType;
import net.minestom.server.advancements.Notification;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.component.DataComponents;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.dialog.Dialog;
import net.minestom.server.dialog.DialogActionButton;
import net.minestom.server.dialog.DialogAfterAction;
import net.minestom.server.dialog.DialogBody;
import net.minestom.server.dialog.DialogMetadata;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.inventory.InventoryClickEvent;
import net.minestom.server.event.inventory.InventoryCloseEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.block.Block;
import net.minestom.server.inventory.Inventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.CustomModelData;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.timer.Task;
import net.minestom.server.utils.time.TimeUnit;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ThreadLocalRandom;

public final class MobArenaManager {

    private static final TextColor ACCENT_GOLD = TextColor.color(0xF59E0B);
    private static final TextColor TEXT_PRIMARY = TextColor.color(0xF8FAFC);

    private static final int MAX_LIVES = 3;
    private static final int MAX_TEAM_SIZE = 5;
    private static final double HP_MULTIPLIER_PER_EXTRA_PLAYER = 1.7;
    private static final int SPECTATOR_RESPAWN_SECONDS = 3;
    private static final double VOID_Y_THRESHOLD = -60.0;
    private static final long LEAVE_CONFIRM_TIMEOUT_MS = 10_000L;
    private static final long MOB_ATTACK_COOLDOWN_MS = 1_150L;
    private static final long POST_HIT_CHASE_DELAY_MS = 250L;
    private static final double MOB_MOVE_SPEED_BLOCKS_PER_SEC = 3.2;
    private static final double MOB_JUMP_SPEED_BLOCKS_PER_SEC = 6.5;
    private static final double MOB_GRAVITY_PER_TICK = 0.8;
    private static final double MOB_ATTR_SPEED = 0.20;

    // Mapowanie na assets/minecraft/items/*.json -> mobarena:item/*
    private static final float CMD_LEVEL_SKULL = 1001f;
    private static final float CMD_LEVEL_BOSS = 1002f;
    private static final float CMD_PLAY_BUTTON = 1003f;
    private static final float CMD_SEARCH_LENS = 1004f;

    private static final String GUI_LOBBY_TITLE = "MobArena — Lobby";
    private static final String GUI_SELECT_LEVEL_TITLE = "MobArena — Wybierz poziom";
    private static final String GUI_INVITE_TITLE = "MobArena — Dodaj członków";
    private static final String GUI_EDIT_LEVEL_PREFIX = "Level ";
    private static final String GUI_LEVEL_PREFIX = "Level ";

    private static final List<EntityType> SUPPORTED_MOBS = List.of(
            EntityType.ZOMBIE,
            EntityType.SKELETON,
            EntityType.SPIDER,
            EntityType.CREEPER,
            EntityType.HUSK,
            EntityType.STRAY
    );

    private record Selection(Instance instance, Point pos1, Point pos2) {}

    private static final class Party {
        final UUID leader;
        final List<UUID> members = Collections.synchronizedList(new ArrayList<>());
        final Set<UUID> ready = ConcurrentHashMap.newKeySet();
        Integer selectedLevel = null;

        Party(UUID leader) {
            this.leader = leader;
            this.members.add(leader);
            this.ready.add(leader);
        }
    }

    private static final class ActiveArena {
        final InstanceContainer instance;
        final String schematicName;
        final boolean editMode;
        final Pos arenaCenter;
        final List<Pos> floorSpawns;
        final List<EntityCreature> mobs = Collections.synchronizedList(new ArrayList<>());
        final Map<UUID, Long> lastAttackMs = new ConcurrentHashMap<>();
        final Map<UUID, Long> resumeChaseAfterMs = new ConcurrentHashMap<>();
        final BossBar bossBar;
        final Map<UUID, GameMode> previousGameModes = new ConcurrentHashMap<>();
        final List<UUID> participants;
        int level;
        boolean bossLevel;
        int totalWaves;
        int currentWave = 0;
        int lives = MAX_LIVES;
        boolean waveInProgress = false;
        boolean waveSpawning = false;
        boolean levelCompleted = false;
        boolean respawningPlayer = false;
        long spawnGraceUntilMs = 0L;
        Task waveTask;
        Task respawnTask;

        ActiveArena(InstanceContainer instance, String schematicName, boolean editMode,
                    Pos arenaCenter, List<Pos> floorSpawns, int level, boolean bossLevel,
                    int totalWaves, List<UUID> participants) {
            this.instance = instance;
            this.schematicName = schematicName;
            this.editMode = editMode;
            this.arenaCenter = arenaCenter;
            this.floorSpawns = floorSpawns;
            this.level = level;
            this.bossLevel = bossLevel;
            this.totalWaves = Math.max(1, totalWaves);
            this.participants = new ArrayList<>(participants);
            this.bossBar = BossBar.bossBar(
                    Component.text("MOBARENA", ACCENT_GOLD, TextDecoration.BOLD),
                    1.0f,
                    BossBar.Color.YELLOW,
                    BossBar.Overlay.PROGRESS
            );
        }
    }

    private static final class LevelConfig {
        final int level;
        boolean bossLevel = false;
        int wavesCount = 3;
        final Map<EntityType, Integer> mobs = new ConcurrentHashMap<>();

        LevelConfig(int level) {
            this.level = level;
        }
    }

    private enum GuiMode {
        LOBBY,
        SELECT_LEVEL,
        INVITE_PLAYERS,
        EDIT_LEVEL
    }

    private record GuiSession(GuiMode mode, int level) {}

    private final Path schematicsDir;
    private final Path levelsFile;
    private final PermissionManager permissions;
    private final SpawnWarpManager spawnWarpManager;

    private final Map<UUID, Selection> selections = new ConcurrentHashMap<>();
    private final Map<UUID, ActiveArena> activeArenas = new ConcurrentHashMap<>();
    private final Map<UUID, Party> partiesByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> pendingInvites = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> unlockedLevels = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> carouselOffsets = new ConcurrentHashMap<>();
    private final Map<UUID, Long> leaveConfirmations = new ConcurrentHashMap<>();
    private final Set<UUID> protectedArenaInstances = ConcurrentHashMap.newKeySet();
    private final Map<Integer, LevelConfig> levels = new ConcurrentSkipListMap<>();
    private final Map<UUID, GuiSession> openGuis = new ConcurrentHashMap<>();

    public MobArenaManager(Path schematicsDir, PermissionManager permissions, SpawnWarpManager spawnWarpManager) {
        this.schematicsDir = schematicsDir.toAbsolutePath().normalize();
        Path parent = this.schematicsDir.getParent();
        this.levelsFile = (parent != null ? parent : this.schematicsDir).resolve("mobarena_levels.txt");
        this.permissions = permissions;
        this.spawnWarpManager = spawnWarpManager;
        try {
            Files.createDirectories(this.schematicsDir);
        } catch (Exception e) {
            e.printStackTrace();
        }
        loadLevels();
        if (levels.isEmpty()) {
            initDefaultLevels();
            saveLevels();
        }
        startAiLoop();
    }

    private void initDefaultLevels() {
        LevelConfig l1 = new LevelConfig(1);
        l1.wavesCount = 3;
        l1.mobs.put(EntityType.ZOMBIE, 3);
        levels.put(1, l1);

        LevelConfig l2 = new LevelConfig(2);
        l2.wavesCount = 4;
        l2.mobs.put(EntityType.ZOMBIE, 4);
        l2.mobs.put(EntityType.SKELETON, 2);
        levels.put(2, l2);

        LevelConfig b3 = new LevelConfig(3);
        b3.bossLevel = true;
        b3.wavesCount = 3;
        b3.mobs.put(EntityType.SKELETON, 4);
        b3.mobs.put(EntityType.CREEPER, 2);
        levels.put(3, b3);
    }

    public void registerListeners(GlobalEventHandler events) {
        events.addListener(PlayerBlockBreakEvent.class, event -> {
            Player player = event.getPlayer();
            if (isWand(player.getItemInMainHand())) {
                event.setCancelled(true);
                Point pt = event.getBlockPosition();
                Selection prev = selections.get(player.getUuid());
                Point pos2 = (prev != null && prev.instance() == player.getInstance()) ? prev.pos2() : null;
                selections.put(player.getUuid(), new Selection(player.getInstance(), pt, pos2));
                player.sendMessage(Component.text("• ", ACCENT_GOLD)
                        .append(Component.text("Ustawiono POS1: ", TEXT_PRIMARY))
                        .append(Component.text(pt.blockX() + ", " + pt.blockY() + ", " + pt.blockZ(), ACCENT_GOLD)));
                return;
            }
            if (isProtectedArenaInstance(event.getInstance())) {
                event.setCancelled(true);
            }
        });

        events.addListener(PlayerBlockInteractEvent.class, event -> {
            Player player = event.getPlayer();
            if (isWand(player.getItemInMainHand())) {
                event.setCancelled(true);
                Point pt = event.getBlockPosition();
                Selection prev = selections.get(player.getUuid());
                Point pos1 = (prev != null && prev.instance() == player.getInstance()) ? prev.pos1() : null;
                selections.put(player.getUuid(), new Selection(player.getInstance(), pos1, pt));
                player.sendMessage(Component.text("• ", ACCENT_GOLD)
                        .append(Component.text("Ustawiono POS2: ", TEXT_PRIMARY))
                        .append(Component.text(pt.blockX() + ", " + pt.blockY() + ", " + pt.blockZ(), ACCENT_GOLD)));
            }
        });

        events.addListener(PlayerBlockPlaceEvent.class, event -> {
            if (isProtectedArenaInstance(event.getInstance())) {
                event.setCancelled(true);
            }
        });

        events.addListener(EntityDamageEvent.class, event -> {
            if (!(event.getEntity() instanceof Player player)) return;
            ActiveArena active = activeArenas.get(player.getUuid());
            if (active == null || active.editMode) return;

            long now = System.currentTimeMillis();
            if (now < active.spawnGraceUntilMs || active.respawningPlayer) {
                event.setCancelled(true);
                return;
            }

            if (player.getHealth() - event.getDamage().getAmount() <= 0.0f) {
                event.setCancelled(true);
                handlePlayerArenaDeath(player, active);
            }
        });

        events.addListener(InventoryPreClickEvent.class, event -> {
            if (openGuis.containsKey(event.getPlayer().getUuid())) {
                event.setCancelled(true);
            }
        });

        events.addListener(InventoryClickEvent.class, event -> {
            Player player = event.getPlayer();
            GuiSession session = openGuis.get(player.getUuid());
            if (session == null) return;

            int slot = event.getSlot();
            if (slot < 0) return;

            switch (session.mode()) {
                case LOBBY -> handleLobbyClick(player, slot);
                case SELECT_LEVEL -> handleSelectLevelClick(player, slot);
                case INVITE_PLAYERS -> handleInviteClick(player, slot);
                case EDIT_LEVEL -> handleEditLevelGuiClick(player, session.level(), slot);
            }
        });

        events.addListener(InventoryCloseEvent.class, event -> openGuis.remove(event.getPlayer().getUuid()));

        events.addListener(PlayerDisconnectEvent.class, event -> {
            UUID uuid = event.getPlayer().getUuid();
            leaveConfirmations.remove(uuid);
            pendingInvites.remove(uuid);
            openGuis.remove(uuid);
            removeFromParty(uuid);
            cleanupArena(uuid, event.getPlayer());
        });
    }

    private boolean isProtectedArenaInstance(Instance instance) {
        return instance != null && protectedArenaInstances.contains(instance.getUuid());
    }

    public void registerCommand() {
        var subArg = ArgumentType.String("sub").setSuggestionCallback((sender, ctx, suggestion) -> {
            suggestion.addEntry(new SuggestionEntry("dialog"));
            suggestion.addEntry(new SuggestionEntry("wyjdz"));
            suggestion.addEntry(new SuggestionEntry("gui"));
            suggestion.addEntry(new SuggestionEntry("schemat"));
            suggestion.addEntry(new SuggestionEntry("level"));
        });

        var actionArg = ArgumentType.String("action").setSuggestionCallback((sender, ctx, suggestion) -> {
            String sub = ctx.getRaw("sub");
            if ("schemat".equalsIgnoreCase(sub)) {
                suggestion.addEntry(new SuggestionEntry("wand"));
                suggestion.addEntry(new SuggestionEntry("create"));
                suggestion.addEntry(new SuggestionEntry("edit"));
                suggestion.addEntry(new SuggestionEntry("save"));
                suggestion.addEntry(new SuggestionEntry("list"));
            } else if ("level".equalsIgnoreCase(sub)) {
                suggestion.addEntry(new SuggestionEntry("gui"));
                suggestion.addEntry(new SuggestionEntry("boss"));
                suggestion.addEntry(new SuggestionEntry("waves"));
                suggestion.addEntry(new SuggestionEntry("add"));
                suggestion.addEntry(new SuggestionEntry("set"));
                suggestion.addEntry(new SuggestionEntry("remove"));
                suggestion.addEntry(new SuggestionEntry("list"));
            }
        });

        var nameArg = ArgumentType.String("name").setSuggestionCallback((sender, ctx, suggestion) -> {
            String sub = ctx.getRaw("sub");
            if ("schemat".equalsIgnoreCase(sub)) {
                for (String s : listSchematics()) {
                    suggestion.addEntry(new SuggestionEntry(s));
                }
            } else if ("level".equalsIgnoreCase(sub)) {
                for (Integer lvl : levels.keySet()) {
                    suggestion.addEntry(new SuggestionEntry(String.valueOf(lvl)));
                }
            }
        });

        var mobArg = ArgumentType.String("mob").setSuggestionCallback((sender, ctx, suggestion) -> {
            for (EntityType type : SUPPORTED_MOBS) {
                suggestion.addEntry(new SuggestionEntry(type.key().value()));
            }
        });

        var countArg = ArgumentType.Integer("count");

        Command cmd = new Command("mobarena", "ma");
        cmd.setDefaultExecutor((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            openLobbyGui(player);
        });

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            switch (sub) {
                case "dialog" -> sendLobbyDialogNotice(player);
                case "wyjdz" -> handleLeaveCommand(player);
                case "gui" -> openLobbyGui(player);
                default -> openLobbyGui(player);
            }
        }, subArg);

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String second = ctx.get(actionArg);

            if ("level".equals(sub)) {
                if (!checkAdmin(player)) return;
                if ("gui".equalsIgnoreCase(second)) {
                    openEditLevelGui(player, 1);
                } else if ("list".equalsIgnoreCase(second)) {
                    sendLevelsList(player);
                } else {
                    player.sendMessage(Component.text("Użycie: /mobarena level <gui|boss|waves|add|set|remove|list>", ACCENT_GOLD));
                }
                return;
            }
            if ("schemat".equals(sub)) {
                if (!checkAdmin(player)) return;
                switch (second.toLowerCase(Locale.ROOT)) {
                    case "wand" -> {
                        ItemStack wand = ItemStack.builder(Material.BLAZE_ROD)
                                .customName(Component.text("Różdżka MobAreny", ACCENT_GOLD, TextDecoration.BOLD))
                                .lore(List.of(
                                        Component.text("LPM: Ustaw POS1", TEXT_PRIMARY),
                                        Component.text("PPM: Ustaw POS2", TEXT_PRIMARY)
                                ))
                                .build();
                        player.getInventory().addItemStack(wand);
                        player.sendMessage(Component.text("• ", ACCENT_GOLD)
                                .append(Component.text("Otrzymałeś różdżkę zaznaczania areny.", TEXT_PRIMARY)));
                    }
                    case "save" -> saveEditedArena(player);
                    case "list" -> {
                        List<String> list = listSchematics();
                        player.sendMessage(Component.text("• ", ACCENT_GOLD)
                                .append(Component.text("Schematy: ", TEXT_PRIMARY))
                                .append(Component.text(list.isEmpty() ? "brak" : String.join(", ", list), ACCENT_GOLD)));
                    }
                    default -> player.sendMessage(Component.text("Użycie: /mobarena schemat <wand|create|edit|save|list>", ACCENT_GOLD));
                }
            }
        }, subArg, actionArg);

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String action = ctx.get(actionArg).toLowerCase(Locale.ROOT);
            String third = ctx.get(nameArg);

            if ("schemat".equals(sub) && checkAdmin(player)) {
                if ("create".equals(action)) {
                    createSchematicFromSelection(player, third);
                } else if ("edit".equals(action)) {
                    startArena(player, third, 1, true);
                }
            } else if ("level".equals(sub) && checkAdmin(player)) {
                int lvl = parseLevel(player, third);
                if (lvl <= 0) return;
                if ("gui".equals(action)) {
                    openEditLevelGui(player, lvl);
                } else if ("boss".equals(action)) {
                    LevelConfig cfg = levels.computeIfAbsent(lvl, LevelConfig::new);
                    cfg.bossLevel = !cfg.bossLevel;
                    saveLevels();
                    player.sendMessage(Component.text("• ", ACCENT_GOLD)
                            .append(Component.text("Level " + lvl + " jest teraz: " + (cfg.bossLevel ? "BOSS LEVEL" : "ZWYKŁY LEVEL"), TEXT_PRIMARY)));
                }
            }
        }, subArg, actionArg, nameArg);

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String action = ctx.get(actionArg).toLowerCase(Locale.ROOT);
            if (!"level".equals(sub) || !"waves".equals(action) || !checkAdmin(player)) return;

            int lvl = parseLevel(player, ctx.get(nameArg));
            if (lvl < 0) return;
            int waves = Math.max(1, Math.min(20, Integer.parseInt(ctx.get(mobArg))));
            LevelConfig cfg = levels.computeIfAbsent(lvl, LevelConfig::new);
            cfg.wavesCount = waves;
            saveLevels();
            player.sendMessage(Component.text("• ", ACCENT_GOLD)
                    .append(Component.text("Level " + lvl + " ma teraz " + waves + " fal.", TEXT_PRIMARY)));
        }, subArg, actionArg, nameArg, mobArg);

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String action = ctx.get(actionArg).toLowerCase(Locale.ROOT);
            if (!"level".equals(sub) || !"remove".equals(action) || !checkAdmin(player)) return;

            int lvl = parseLevel(player, ctx.get(nameArg));
            if (lvl < 0) return;
            EntityType mob = parseMob(player, ctx.get(mobArg));
            if (mob == null) return;

            LevelConfig cfg = levels.get(lvl);
            if (cfg != null) {
                cfg.mobs.remove(mob);
                saveLevels();
                player.sendMessage(Component.text("• ", ACCENT_GOLD)
                        .append(Component.text("Usunięto " + mob.key().value() + " z levelu " + lvl + ".", TEXT_PRIMARY)));
            }
        }, subArg, actionArg, nameArg, mobArg);

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String action = ctx.get(actionArg).toLowerCase(Locale.ROOT);
            if (!"level".equals(sub) || !checkAdmin(player)) return;

            int lvl = parseLevel(player, ctx.get(nameArg));
            if (lvl < 0) return;
            EntityType mob = parseMob(player, ctx.get(mobArg));
            if (mob == null) return;
            int count = Math.max(0, ctx.get(countArg));

            LevelConfig cfg = levels.computeIfAbsent(lvl, LevelConfig::new);
            if (count == 0) {
                cfg.mobs.remove(mob);
            } else if ("add".equals(action)) {
                cfg.mobs.merge(mob, count, Integer::sum);
            } else if ("set".equals(action)) {
                cfg.mobs.put(mob, count);
            } else {
                player.sendMessage(Component.text("Użyj add lub set.", ACCENT_GOLD));
                return;
            }
            saveLevels();
            player.sendMessage(Component.text("• ", ACCENT_GOLD)
                    .append(Component.text("Level " + lvl + " -> " + mob.key().value() + " x" + cfg.mobs.getOrDefault(mob, 0), TEXT_PRIMARY)));
        }, subArg, actionArg, nameArg, mobArg, countArg);

        Command teamJoin = new Command("teamjoin");
        teamJoin.setDefaultExecutor((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            UUID leaderId = pendingInvites.remove(player.getUuid());
            if (leaderId == null) {
                player.sendMessage(Component.text("• ", ACCENT_GOLD)
                        .append(Component.text("Nie masz żadnego zaproszenia do drużyny.", TEXT_PRIMARY)));
                return;
            }
            Party party = partiesByPlayer.get(leaderId);
            if (party == null || party.members.size() >= MAX_TEAM_SIZE) {
                player.sendMessage(Component.text("• ", ACCENT_GOLD)
                        .append(Component.text("Drużyna nie istnieje lub jest już pełna (max 5).", TEXT_PRIMARY)));
                return;
            }
            removeFromParty(player.getUuid());
            party.members.add(player.getUuid());
            partiesByPlayer.put(player.getUuid(), party);
            player.sendNotification(new Notification(
                    Component.text("Dołączono do drużyny!", ACCENT_GOLD, TextDecoration.BOLD),
                    FrameType.TASK,
                    Material.SPRUCE_PLANKS
            ));
            openLobbyGui(player);
        });

        MinecraftServer.getCommandManager().register(cmd);
        MinecraftServer.getCommandManager().register(teamJoin);
    }

    private void sendLobbyDialogNotice(Player player) {
        Party party = getOrCreateParty(player.getUuid());
        int targetLevel = party.selectedLevel != null ? party.selectedLevel : getUnlockedLevel(party.leader);
        LevelConfig cfg = levels.computeIfAbsent(targetLevel, LevelConfig::new);
        String playLabel = party.selectedLevel != null ? "Pokonaj Wybrany poziom" : "Pokonaj Następny Poziom";

        Dialog dialog = new Dialog.MultiAction(
                new DialogMetadata(
                        Component.text("MobArena — Level " + targetLevel + (cfg.bossLevel ? " [BOSS]" : ""), ACCENT_GOLD, TextDecoration.BOLD),
                        null,
                        true,
                        false,
                        DialogAfterAction.CLOSE,
                        List.of(
                                new DialogBody.PlainMessage(
                                        Component.text("Drużyna: " + party.members.size() + "/" + MAX_TEAM_SIZE, TEXT_PRIMARY),
                                        DialogBody.PlainMessage.DEFAULT_WIDTH
                                )
                        ),
                        List.of()
                ),
                List.of(
                        new DialogActionButton(Component.text(playLabel, ACCENT_GOLD), null, DialogActionButton.DEFAULT_WIDTH, null),
                        new DialogActionButton(Component.text("Wybierz poziom", TEXT_PRIMARY), null, DialogActionButton.DEFAULT_WIDTH, null)
                ),
                null,
                1
        );

        player.sendMessage(Component.text("Otwórz menu MobAreny (Dialog)", ACCENT_GOLD, TextDecoration.BOLD)
                .clickEvent(ClickEvent.showDialog(dialog)));
    }

    private void sendTeamInviteNotification(Player leader, Player target) {
        target.sendNotification(new Notification(
                Component.text("Zaproszenie od: " + leader.getUsername(), ACCENT_GOLD, TextDecoration.BOLD),
                FrameType.GOAL,
                Material.SPRUCE_PLANKS
        ));
        showTitle(target,
                Component.text("ZAPROSZENIE", ACCENT_GOLD, TextDecoration.BOLD),
                Component.text("Gracz: " + leader.getUsername() + " • /teamjoin", TEXT_PRIMARY),
                4);
        target.sendMessage(Component.text("Jesteś zaproszony do drużyny od Gracza: " + leader.getUsername() + " — wpisz /teamjoin", ACCENT_GOLD));
    }

    private Party getOrCreateParty(UUID uuid) {
        return partiesByPlayer.computeIfAbsent(uuid, Party::new);
    }

    private void removeFromParty(UUID uuid) {
        Party p = partiesByPlayer.remove(uuid);
        if (p == null) return;
        p.members.remove(uuid);
        p.ready.remove(uuid);
    }

    private int getUnlockedLevel(UUID uuid) {
        return unlockedLevels.getOrDefault(uuid, 1);
    }

    private ItemStack levelSkullIcon(int lvl, LevelConfig cfg, boolean locked, boolean selected) {
        boolean isBoss = cfg.bossLevel;
        Material mat = locked
                ? Material.BARRIER
                : (isBoss ? Material.WITHER_SKELETON_SKULL : Material.SKELETON_SKULL);
        float cmd = isBoss ? CMD_LEVEL_BOSS : CMD_LEVEL_SKULL;

        List<Component> lore = new ArrayList<>();
        lore.add(Component.text(isBoss ? "Typ: BOSS LEVEL" : "Typ: Zwykły level", ACCENT_GOLD));
        lore.add(Component.text("Fale: " + cfg.wavesCount, TEXT_PRIMARY));
        if (locked) {
            lore.add(Component.text("Zablokowany", TEXT_PRIMARY));
        } else if (selected) {
            lore.add(Component.text("Wybrany poziom", ACCENT_GOLD, TextDecoration.BOLD));
        }

        return ItemStack.builder(mat)
                .set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of(cmd), List.of(), List.of(), List.of()))
                .customName(Component.text(GUI_LEVEL_PREFIX + lvl + (isBoss ? " [BOSS]" : ""), ACCENT_GOLD, TextDecoration.BOLD))
                .lore(lore)
                .build();
    }

    private ItemStack plankBorder() {
        return ItemStack.builder(Material.OAK_PLANKS)
                .customName(Component.text(" ", TEXT_PRIMARY))
                .build();
    }

    private ItemStack playerHead(UUID uuid) {
        Player p = MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                .filter(pl -> pl.getUuid().equals(uuid))
                .findFirst()
                .orElse(null);
        String name = p != null ? p.getUsername() : uuid.toString().substring(0, 8);
        return ItemStack.builder(Material.PLAYER_HEAD)
                .set(DataComponents.PROFILE, new ResolvableProfile(new ResolvableProfile.Partial(name, uuid, List.of())))
                .customName(Component.text(name, ACCENT_GOLD, TextDecoration.BOLD))
                .build();
    }

    private void openLobbyGui(Player player) {
        Party party = getOrCreateParty(player.getUuid());
        boolean isLeader = party.leader.equals(player.getUuid());
        int targetLevel = party.selectedLevel != null ? party.selectedLevel : getUnlockedLevel(party.leader);
        LevelConfig cfg = levels.computeIfAbsent(targetLevel, LevelConfig::new);

        Inventory inv = new Inventory(InventoryType.CHEST_3_ROW, Component.text(GUI_LOBBY_TITLE));
        ItemStack wood = plankBorder();
        for (int i = 0; i < 27; i++) inv.setItemStack(i, wood);

        inv.setItemStack(4, levelSkullIcon(targetLevel, cfg, false, party.selectedLevel != null));

        if (isLeader) {
            String label = party.selectedLevel != null ? "Pokonaj Wybrany poziom" : "Pokonaj Następny Poziom";
            inv.setItemStack(13, ItemStack.builder(Material.LIME_DYE)
                    .set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of(CMD_PLAY_BUTTON), List.of(), List.of(), List.of()))
                    .customName(Component.text("▶ " + label, ACCENT_GOLD, TextDecoration.BOLD))
                    .lore(List.of(
                            Component.text("Level " + targetLevel + (cfg.bossLevel ? " [BOSS]" : ""), TEXT_PRIMARY),
                            Component.text("Mnożnik HP: x" + String.format(Locale.US, "%.2f", Math.pow(HP_MULTIPLIER_PER_EXTRA_PLAYER, party.members.size() - 1)), TEXT_PRIMARY)
                    ))
                    .build());

            inv.setItemStack(11, ItemStack.builder(Material.COMPASS)
                    .customName(Component.text("Wybierz poziom", ACCENT_GOLD, TextDecoration.BOLD))
                    .build());

            inv.setItemStack(15, ItemStack.builder(Material.PAPER)
                    .set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of(CMD_SEARCH_LENS), List.of(), List.of(), List.of()))
                    .customName(Component.text("Dodaj członków", ACCENT_GOLD, TextDecoration.BOLD))
                    .lore(List.of(Component.text("Drużyna: " + party.members.size() + "/" + MAX_TEAM_SIZE, TEXT_PRIMARY)))
                    .build());
        } else {
            boolean isReady = party.ready.contains(player.getUuid());
            inv.setItemStack(13, ItemStack.builder(isReady ? Material.LIME_CONCRETE : Material.SPRUCE_PLANKS)
                    .customName(Component.text("Gotowość" + (isReady ? " (OK)" : ""), ACCENT_GOLD, TextDecoration.BOLD))
                    .build());
        }

        int[] headSlots = {18, 19, 20, 21, 22};
        for (int i = 0; i < party.members.size() && i < headSlots.length; i++) {
            inv.setItemStack(headSlots[i], playerHead(party.members.get(i)));
        }

        openGuis.put(player.getUuid(), new GuiSession(GuiMode.LOBBY, targetLevel));
        player.openInventory(inv);
    }

    private void handleLobbyClick(Player player, int slot) {
        Party party = getOrCreateParty(player.getUuid());
        boolean isLeader = party.leader.equals(player.getUuid());

        if (!isLeader) {
            if (slot == 13) {
                if (!party.ready.add(player.getUuid())) {
                    party.ready.remove(player.getUuid());
                }
                openLobbyGui(player);
            }
            return;
        }

        if (slot == 11) {
            openSelectLevelGui(player, 0);
        } else if (slot == 15) {
            openInviteGui(player);
        } else if (slot == 13) {
            int lvl = party.selectedLevel != null ? party.selectedLevel : getUnlockedLevel(player.getUuid());
            List<String> schematics = listSchematics();
            if (schematics.isEmpty()) {
                player.sendMessage(Component.text("• ", ACCENT_GOLD)
                        .append(Component.text("Brak zapisanych schematów areny!", TEXT_PRIMARY)));
                return;
            }
            player.closeInventory();
            startArena(player, schematics.get(0), lvl, false);
        }
    }

    private void openSelectLevelGui(Player player, int offset) {
        int unlocked = getUnlockedLevel(player.getUuid());
        List<Integer> allLevels = new ArrayList<>(levels.keySet());
        int maxOffset = Math.max(0, allLevels.size() - 5);
        int clamped = Math.max(0, Math.min(maxOffset, offset));
        carouselOffsets.put(player.getUuid(), clamped);

        Inventory inv = new Inventory(InventoryType.CHEST_3_ROW, Component.text(GUI_SELECT_LEVEL_TITLE));
        ItemStack wood = plankBorder();
        for (int i = 0; i < 27; i++) inv.setItemStack(i, wood);

        inv.setItemStack(9, ItemStack.builder(Material.ARROW)
                .customName(Component.text("← W lewo (kółko w górę)", ACCENT_GOLD))
                .build());
        inv.setItemStack(17, ItemStack.builder(Material.ARROW)
                .customName(Component.text("W prawo (kółko w dół) →", ACCENT_GOLD))
                .build());

        Party party = getOrCreateParty(player.getUuid());
        for (int i = 0; i < 5 && (clamped + i) < allLevels.size(); i++) {
            int lvl = allLevels.get(clamped + i);
            LevelConfig cfg = levels.get(lvl);
            boolean locked = lvl > unlocked;
            boolean selected = Objects.equals(party.selectedLevel, lvl);
            inv.setItemStack(11 + i, levelSkullIcon(lvl, cfg, locked, selected));
        }

        inv.setItemStack(26, ItemStack.builder(Material.SPRUCE_DOOR)
                .customName(Component.text("Powrót", TEXT_PRIMARY))
                .build());

        openGuis.put(player.getUuid(), new GuiSession(GuiMode.SELECT_LEVEL, clamped));
        player.openInventory(inv);
    }

    private void handleSelectLevelClick(Player player, int slot) {
        int offset = carouselOffsets.getOrDefault(player.getUuid(), 0);
        if (slot == 9) {
            openSelectLevelGui(player, offset - 1);
            return;
        }
        if (slot == 17) {
            openSelectLevelGui(player, offset + 1);
            return;
        }
        if (slot == 26) {
            openLobbyGui(player);
            return;
        }
        if (slot >= 11 && slot <= 15) {
            List<Integer> allLevels = new ArrayList<>(levels.keySet());
            int idx = offset + (slot - 11);
            if (idx < 0 || idx >= allLevels.size()) return;
            int lvl = allLevels.get(idx);
            if (lvl > getUnlockedLevel(player.getUuid())) return;
            Party party = getOrCreateParty(player.getUuid());
            party.selectedLevel = lvl;
            openLobbyGui(player);
        }
    }

    private void openInviteGui(Player player) {
        Inventory inv = new Inventory(InventoryType.CHEST_3_ROW, Component.text(GUI_INVITE_TITLE));
        ItemStack wood = plankBorder();
        for (int i = 0; i < 27; i++) inv.setItemStack(i, wood);

        List<Player> online = MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                .filter(p -> !p.getUuid().equals(player.getUuid()))
                .limit(18)
                .toList();

        for (int i = 0; i < online.size(); i++) {
            Player target = online.get(i);
            inv.setItemStack(i, ItemStack.builder(Material.PLAYER_HEAD)
                    .set(DataComponents.PROFILE, new ResolvableProfile(new ResolvableProfile.Partial(target.getUsername(), target.getUuid(), List.of())))
                    .customName(Component.text("Zaproś: " + target.getUsername(), ACCENT_GOLD))
                    .build());
        }

        inv.setItemStack(22, ItemStack.builder(Material.PAPER)
                .set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of(CMD_SEARCH_LENS), List.of(), List.of(), List.of()))
                .customName(Component.text("Wyszukaj gracza (użyj /teamjoin u celu)", ACCENT_GOLD))
                .build());
        inv.setItemStack(26, ItemStack.builder(Material.SPRUCE_DOOR)
                .customName(Component.text("Powrót", TEXT_PRIMARY))
                .build());

        openGuis.put(player.getUuid(), new GuiSession(GuiMode.INVITE_PLAYERS, -1));
        player.openInventory(inv);
    }

    private void handleInviteClick(Player player, int slot) {
        if (slot == 26) {
            openLobbyGui(player);
            return;
        }
        if (slot >= 0 && slot < 18) {
            List<Player> online = MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                    .filter(p -> !p.getUuid().equals(player.getUuid()))
                    .limit(18)
                    .toList();
            if (slot >= online.size()) return;
            Player target = online.get(slot);
            Party party = getOrCreateParty(player.getUuid());
            if (party.members.size() >= MAX_TEAM_SIZE) {
                player.sendMessage(Component.text("Drużyna ma już maksymalnie 5 osób.", ACCENT_GOLD));
                return;
            }
            pendingInvites.put(target.getUuid(), player.getUuid());
            sendTeamInviteNotification(player, target);
            player.sendMessage(Component.text("Wysłano zaproszenie do " + target.getUsername(), TEXT_PRIMARY));
        }
    }

    private void openEditLevelGui(Player player, int level) {
        LevelConfig cfg = levels.computeIfAbsent(level, LevelConfig::new);
        Inventory inv = new Inventory(InventoryType.CHEST_3_ROW, Component.text(GUI_EDIT_LEVEL_PREFIX + level));
        ItemStack wood = plankBorder();
        for (int i = 0; i < 27; i++) inv.setItemStack(i, wood);

        for (int i = 0; i < SUPPORTED_MOBS.size(); i++) {
            EntityType type = SUPPORTED_MOBS.get(i);
            int count = cfg.mobs.getOrDefault(type, 0);
            inv.setItemStack(i, ItemStack.builder(Material.SPAWNER)
                    .amount(Math.max(1, Math.min(64, count)))
                    .customName(Component.text(type.key().value() + " x" + count, ACCENT_GOLD))
                    .build());
        }
        inv.setItemStack(23, ItemStack.builder(cfg.bossLevel ? Material.WITHER_SKELETON_SKULL : Material.SKELETON_SKULL)
                .set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(List.of(cfg.bossLevel ? CMD_LEVEL_BOSS : CMD_LEVEL_SKULL), List.of(), List.of(), List.of()))
                .customName(Component.text("Typ: " + (cfg.bossLevel ? "BOSS LEVEL" : "ZWYKŁY LEVEL"), ACCENT_GOLD, TextDecoration.BOLD))
                .build());
        inv.setItemStack(24, ItemStack.builder(Material.CLOCK)
                .customName(Component.text("Fale: " + cfg.wavesCount, ACCENT_GOLD))
                .build());
        inv.setItemStack(26, ItemStack.builder(Material.SPRUCE_DOOR)
                .customName(Component.text("Zamknij", TEXT_PRIMARY))
                .build());
        openGuis.put(player.getUuid(), new GuiSession(GuiMode.EDIT_LEVEL, level));
        player.openInventory(inv);
    }

    private void handleEditLevelGuiClick(Player player, int level, int slot) {
        LevelConfig cfg = levels.computeIfAbsent(level, LevelConfig::new);
        if (slot == 26) {
            player.closeInventory();
            return;
        }
        if (slot == 23) {
            cfg.bossLevel = !cfg.bossLevel;
            saveLevels();
            openEditLevelGui(player, level);
            return;
        }
        if (slot == 24) {
            cfg.wavesCount = cfg.wavesCount >= 8 ? 1 : cfg.wavesCount + 1;
            saveLevels();
            openEditLevelGui(player, level);
            return;
        }
        if (slot >= 0 && slot < SUPPORTED_MOBS.size()) {
            EntityType type = SUPPORTED_MOBS.get(slot);
            int cur = cfg.mobs.getOrDefault(type, 0);
            int next = cur >= 10 ? 0 : cur + 1;
            if (next == 0) cfg.mobs.remove(type);
            else cfg.mobs.put(type, next);
            saveLevels();
            openEditLevelGui(player, level);
        }
    }

    private double hpMultiplierForParty(Party party) {
        int size = party == null ? 1 : Math.min(MAX_TEAM_SIZE, Math.max(1, party.members.size()));
        return Math.pow(HP_MULTIPLIER_PER_EXTRA_PLAYER, size - 1);
    }

    private void showTitle(Player player, Component title, Component subtitle, int staySeconds) {
        Title.Times times = Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(Math.max(1, staySeconds)), Duration.ofMillis(350));
        player.showTitle(Title.title(title, subtitle, times));
    }

    private void updateBossBar(Player player, ActiveArena active, int totalWaveMobs) {
        int alive = active.mobs.size();
        float progress = totalWaveMobs <= 0 ? 0.0f : Math.max(0.0f, Math.min(1.0f, (float) alive / totalWaveMobs));
        String tag = active.bossLevel ? " [BOSS]" : "";
        active.bossBar.name(Component.text("MOBARENA ", ACCENT_GOLD, TextDecoration.BOLD)
                .append(Component.text("• Level " + active.level + tag + " • Fala " + active.currentWave + "/" + active.totalWaves + " • Życia " + active.lives + "/" + MAX_LIVES + " • Moby " + alive, TEXT_PRIMARY)));
        active.bossBar.progress(progress);
        active.bossBar.color(active.bossLevel ? BossBar.Color.RED : BossBar.Color.YELLOW);
        player.showBossBar(active.bossBar);
    }

    private void handlePlayerArenaDeath(Player player, ActiveArena active) {
        if (active.respawningPlayer || active.levelCompleted) return;
        active.respawningPlayer = true;
        active.waveInProgress = false;
        active.waveSpawning = false;
        if (active.waveTask != null) active.waveTask.cancel();
        clearMobs(active);

        int resumeWave = Math.max(1, active.currentWave);
        active.lives = Math.max(0, active.lives - 1);
        UUID uuid = player.getUuid();

        player.heal();
        player.setVelocity(Vec.ZERO);
        player.setGameMode(GameMode.SPECTATOR);

        if (active.lives <= 0) {
            active.levelCompleted = true;
            showTitle(player, Component.text("KONIEC GRY", ACCENT_GOLD, TextDecoration.BOLD), Component.text("0/3 żyć", TEXT_PRIMARY), 3);
            MinecraftServer.getSchedulerManager().buildTask(() -> {
                if (player.isOnline()) {
                    player.setGameMode(active.previousGameModes.getOrDefault(uuid, GameMode.SURVIVAL));
                    player.heal();
                    spawnWarpManager.teleportToSpawnInstant(player);
                    refreshPlayerPermissionsAfterWorldSwitch(player);
                }
                cleanupArena(uuid, player);
            }).delay(Duration.ofSeconds(SPECTATOR_RESPAWN_SECONDS)).schedule();
            return;
        }

        final int[] remaining = {SPECTATOR_RESPAWN_SECONDS};
        active.respawnTask = MinecraftServer.getSchedulerManager().buildTask(() -> {
            ActiveArena current = activeArenas.get(uuid);
            if (current != active || !player.isOnline()) return;
            if (remaining[0] > 0) {
                player.sendActionBar(Component.text("Odrodzenie za " + remaining[0] + "s", ACCENT_GOLD));
                remaining[0]--;
                return;
            }
            if (active.respawnTask != null) {
                active.respawnTask.cancel();
                active.respawnTask = null;
            }
            player.setGameMode(active.previousGameModes.getOrDefault(uuid, GameMode.SURVIVAL));
            player.heal();
            player.teleport(active.arenaCenter);
            active.respawningPlayer = false;
            scheduleWave(player, active, resumeWave);
        }).repeat(1, TimeUnit.SECOND).schedule();
    }

    private void scheduleWave(Player player, ActiveArena active, int waveNumber) {
        if (active.levelCompleted || active.respawningPlayer) return;
        active.currentWave = waveNumber;
        active.waveInProgress = true;
        active.waveSpawning = true;
        showTitle(player, Component.text("FALA " + waveNumber + "/" + active.totalWaves, ACCENT_GOLD, TextDecoration.BOLD), Component.text("Level " + active.level, TEXT_PRIMARY), 2);
        active.waveTask = MinecraftServer.getSchedulerManager().buildTask(() -> {
            ActiveArena current = activeArenas.get(player.getUuid());
            if (current != active || !player.isOnline() || active.levelCompleted || active.respawningPlayer) return;
            spawnWave(player, active, waveNumber);
        }).delay(Duration.ofSeconds(3)).schedule();
    }

    private void spawnWave(Player player, ActiveArena active, int waveNumber) {
        clearMobs(active);
        active.currentWave = waveNumber;
        active.waveInProgress = true;

        LevelConfig cfg = levels.get(active.level);
        Map<EntityType, Integer> baseMobs = (cfg != null && !cfg.mobs.isEmpty()) ? cfg.mobs : Map.of(EntityType.ZOMBIE, 3);
        double mult = hpMultiplierForParty(partiesByPlayer.get(player.getUuid()));
        double baseHp = (active.bossLevel ? 45.0 : 10.0) + (active.level - 1) * 4.0;
        double scaledHp = baseHp * mult;

        int spawned = 0;
        List<Pos> pool = active.floorSpawns.isEmpty() ? List.of(active.arenaCenter) : active.floorSpawns;
        for (var entry : baseMobs.entrySet()) {
            EntityType type = entry.getKey();
            int count = entry.getValue() + (waveNumber - 1);
            for (int i = 0; i < count; i++) {
                Pos base = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
                EntityCreature mob = new EntityCreature(type);
                mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(scaledHp);
                mob.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(MOB_ATTR_SPEED);
                mob.heal();
                mob.setInstance(active.instance, new Pos(base.x(), base.y() + 0.1, base.z()));
                active.mobs.add(mob);
                spawned++;
            }
        }
        active.spawnGraceUntilMs = System.currentTimeMillis() + 1500L;
        active.waveSpawning = false;
        updateBossBar(player, active, Math.max(1, spawned));
    }

    private void completeLevelAndReturnToSpawn(Player player, UUID uuid, ActiveArena active) {
        if (active.levelCompleted) return;
        active.levelCompleted = true;
        active.waveInProgress = false;
        active.waveSpawning = false;

        int currentUnlock = getUnlockedLevel(uuid);
        if (active.level >= currentUnlock) {
            unlockedLevels.put(uuid, active.level + 1);
        }
        Party party = partiesByPlayer.get(uuid);
        if (party != null && party.leader.equals(uuid)) {
            party.selectedLevel = null;
        }

        showTitle(player, Component.text("UKOŃCZONO", ACCENT_GOLD, TextDecoration.BOLD), Component.text("Level " + active.level, TEXT_PRIMARY), 3);
        MinecraftServer.getSchedulerManager().buildTask(() -> {
            if (player.isOnline()) {
                player.setGameMode(active.previousGameModes.getOrDefault(uuid, GameMode.SURVIVAL));
                spawnWarpManager.teleportToSpawnInstant(player);
                refreshPlayerPermissionsAfterWorldSwitch(player);
            }
            cleanupArena(uuid, player);
        }).delay(Duration.ofSeconds(2)).schedule();
    }

    private void startAiLoop() {
        MinecraftServer.getSchedulerManager().buildTask(() -> {
            long now = System.currentTimeMillis();
            for (var entry : new ArrayList<>(activeArenas.entrySet())) {
                UUID uuid = entry.getKey();
                ActiveArena active = entry.getValue();
                if (active.editMode || active.levelCompleted || active.respawningPlayer) continue;

                Player player = MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                        .filter(p -> p.getUuid().equals(uuid))
                        .findFirst()
                        .orElse(null);
                if (player == null || !player.isOnline() || !Objects.equals(player.getInstance(), active.instance)) continue;

                if (player.getPosition().y() < VOID_Y_THRESHOLD) {
                    player.setVelocity(Vec.ZERO);
                    player.teleport(active.arenaCenter);
                }
                if (player.isDead() || player.getHealth() <= 0) {
                    handlePlayerArenaDeath(player, active);
                    continue;
                }

                active.mobs.removeIf(m -> m.isRemoved() || m.getHealth() <= 0);
                updateBossBar(player, active, Math.max(active.mobs.size(), 1));

                Pos targetPos = player.getPosition();
                for (EntityCreature mob : new ArrayList<>(active.mobs)) {
                    if (mob.isRemoved()) continue;
                    Pos mobPos = mob.getPosition();
                    double dx = targetPos.x() - mobPos.x();
                    double dz = targetPos.z() - mobPos.z();
                    double distSq = dx * dx + dz * dz;
                    mob.lookAt(player);

                    long resumeAfter = active.resumeChaseAfterMs.getOrDefault(mob.getUuid(), 0L);
                    if (now < resumeAfter) continue;

                    if (distSq > 2.8) {
                        double len = Math.sqrt(distSq);
                        if (len > 0.001) {
                            double nx = dx / len;
                            double nz = dz / len;
                            double vy = !mob.isOnGround()
                                    ? Math.max(-15.0, mob.getVelocity().y() - MOB_GRAVITY_PER_TICK)
                                    : (hasStepInFront(active.instance, mobPos, nx, nz) ? MOB_JUMP_SPEED_BLOCKS_PER_SEC : 0.0);
                            mob.setVelocity(new Vec(nx * MOB_MOVE_SPEED_BLOCKS_PER_SEC, vy, nz * MOB_MOVE_SPEED_BLOCKS_PER_SEC));
                        }
                    } else {
                        long lastAtk = active.lastAttackMs.getOrDefault(mob.getUuid(), 0L);
                        if (now - lastAtk >= MOB_ATTACK_COOLDOWN_MS) {
                            active.lastAttackMs.put(mob.getUuid(), now);
                            active.resumeChaseAfterMs.put(mob.getUuid(), now + POST_HIT_CHASE_DELAY_MS);
                            float dmg = active.bossLevel ? 4.0f : 2.0f;
                            if (player.getHealth() - dmg <= 0.0f) {
                                handlePlayerArenaDeath(player, active);
                                break;
                            }
                            player.damage(DamageType.MOB_ATTACK, dmg);
                            mob.swingMainHand();
                        }
                    }
                }

                if (active.waveInProgress && !active.waveSpawning && now >= active.spawnGraceUntilMs && active.mobs.isEmpty()) {
                    active.waveInProgress = false;
                    if (active.currentWave < active.totalWaves) {
                        scheduleWave(player, active, active.currentWave + 1);
                    } else {
                        completeLevelAndReturnToSpawn(player, uuid, active);
                    }
                }
            }
        }).repeat(1, TimeUnit.SERVER_TICK).schedule();
    }

    private boolean hasStepInFront(InstanceContainer instance, Pos mobPos, double nx, double nz) {
        int fx = (int) Math.floor(mobPos.x() + nx * 0.8);
        int fz = (int) Math.floor(mobPos.z() + nz * 0.8);
        int fy = (int) Math.floor(mobPos.y());
        return !instance.getBlock(fx, fy, fz).isAir() && instance.getBlock(fx, fy + 1, fz).isAir();
    }

    private void clearMobs(ActiveArena active) {
        synchronized (active.mobs) {
            for (Entity mob : active.mobs) {
                if (!mob.isRemoved()) mob.remove();
            }
            active.mobs.clear();
        }
        active.lastAttackMs.clear();
        active.resumeChaseAfterMs.clear();
    }

    private void saveLevels() {
        try {
            List<String> lines = new ArrayList<>();
            for (var entry : levels.entrySet()) {
                int lvl = entry.getKey();
                LevelConfig cfg = entry.getValue();
                lines.add("LEVEL;" + lvl + ";" + cfg.wavesCount + ";" + cfg.bossLevel);
                for (var m : cfg.mobs.entrySet()) {
                    lines.add("MOB;" + lvl + ";" + m.getKey().key().asString() + ";" + m.getValue());
                }
            }
            Files.write(levelsFile, lines, StandardCharsets.UTF_8);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void loadLevels() {
        if (!Files.exists(levelsFile)) return;
        try {
            for (String line : Files.readAllLines(levelsFile, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                String[] parts = line.split(";");
                if ("LEVEL".equals(parts[0]) && parts.length >= 3) {
                    int lvl = Integer.parseInt(parts[1]);
                    int waves = Math.max(1, Integer.parseInt(parts[2]));
                    LevelConfig cfg = levels.computeIfAbsent(lvl, LevelConfig::new);
                    cfg.wavesCount = waves;
                    if (parts.length >= 4) cfg.bossLevel = Boolean.parseBoolean(parts[3]);
                } else if ("MOB".equals(parts[0]) && parts.length >= 4) {
                    int lvl = Integer.parseInt(parts[1]);
                    String rawType = parts[2].trim().toLowerCase(Locale.ROOT);
                    if (!rawType.contains(":")) rawType = "minecraft:" + rawType;
                    EntityType type = EntityType.fromKey(rawType);
                    if (type != null) {
                        int count = Math.max(1, Integer.parseInt(parts[3]));
                        levels.computeIfAbsent(lvl, LevelConfig::new).mobs.put(type, count);
                    }
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void sendLevelsList(Player player) {
        for (var entry : levels.entrySet()) {
            LevelConfig cfg = entry.getValue();
            player.sendMessage(Component.text("Level " + entry.getKey() + (cfg.bossLevel ? " [BOSS]" : "") + " (" + cfg.wavesCount + " fal)", ACCENT_GOLD));
        }
    }

    private int parseLevel(Player player, String raw) {
        try {
            int lvl = Integer.parseInt(raw);
            return lvl > 0 ? lvl : -1;
        } catch (NumberFormatException e) {
            player.sendMessage(Component.text("Podaj numer levelu >= 1.", ACCENT_GOLD));
            return -1;
        }
    }

    private EntityType parseMob(Player player, String raw) {
        String key = raw.trim().toLowerCase(Locale.ROOT);
        if (!key.contains(":")) key = "minecraft:" + key;
        EntityType type = EntityType.fromKey(key);
        if (type == null) player.sendMessage(Component.text("Nieznany typ moba: " + raw, ACCENT_GOLD));
        return type;
    }

    private void handleLeaveCommand(Player player) {
        UUID uuid = player.getUuid();
        ActiveArena active = activeArenas.get(uuid);
        if (active == null) {
            player.sendMessage(Component.text("Nie jesteś obecnie na żadnej arenie.", TEXT_PRIMARY));
            return;
        }
        long now = System.currentTimeMillis();
        Long req = leaveConfirmations.get(uuid);
        if (req == null || (now - req) > LEAVE_CONFIRM_TIMEOUT_MS) {
            leaveConfirmations.put(uuid, now);
            player.sendMessage(Component.text("Wpisz /mobarena wyjdz ponownie w ciągu 10s.", ACCENT_GOLD));
            return;
        }
        leaveConfirmations.remove(uuid);
        player.setGameMode(active.previousGameModes.getOrDefault(uuid, GameMode.SURVIVAL));
        spawnWarpManager.teleportToSpawnInstant(player);
        refreshPlayerPermissionsAfterWorldSwitch(player);
        cleanupArena(uuid, player);
    }

    private void startArena(Player player, String schematicName, int level, boolean editMode) {
        Path file = resolveSchematicFile(schematicName);
        if (file == null || !Files.exists(file)) {
            player.sendMessage(Component.text("Nie znaleziono schematu: " + schematicName, ACCENT_GOLD));
            return;
        }
        cleanupArena(player.getUuid(), player);

        InstanceContainer arenaInstance = MinecraftServer.getInstanceManager().createInstanceContainer();
        arenaInstance.setChunkSupplier(LightingChunk::new);
        arenaInstance.setTimeRate(0);
        arenaInstance.setTime(6000);
        if (!editMode) protectedArenaInstances.add(arenaInstance.getUuid());

        int sizeX = 11, sizeY = 3, sizeZ = 14;
        List<int[]> placedBlocks = new ArrayList<>();
        try {
            int minY = 40;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                if (line.startsWith("#SIZE;")) {
                    String[] s = line.split(";");
                    if (s.length >= 4) {
                        sizeX = Integer.parseInt(s[1]);
                        sizeY = Integer.parseInt(s[2]);
                        sizeZ = Integer.parseInt(s[3]);
                    }
                    continue;
                }
                String[] parts = line.split(";", 4);
                if (parts.length < 4) continue;
                int x = Integer.parseInt(parts[0]);
                int y = minY + Integer.parseInt(parts[1]);
                int z = Integer.parseInt(parts[2]);
                Block block = deserializeBlock(parts[3]);
                arenaInstance.setBlock(x, y, z, block);
                if (!block.isAir()) placedBlocks.add(new int[]{x, y, z});
            }
        } catch (Exception e) {
            e.printStackTrace();
            return;
        }

        List<Pos> floorSpawns = collectFloorSpawns(arenaInstance, placedBlocks);
        LevelConfig cfg = levels.computeIfAbsent(level, LevelConfig::new);
        Party party = getOrCreateParty(player.getUuid());
        Pos spawnOnArena = !floorSpawns.isEmpty()
                ? floorSpawns.get(floorSpawns.size() / 2)
                : new Pos(sizeX / 2.0 + 0.5, 42.0, sizeZ / 2.0 + 0.5);

        ActiveArena active = new ActiveArena(arenaInstance, schematicName, editMode, spawnOnArena, floorSpawns, level, cfg.bossLevel, cfg.wavesCount, party.members);
        active.previousGameModes.put(player.getUuid(), player.getGameMode() == GameMode.SPECTATOR ? GameMode.SURVIVAL : player.getGameMode());
        activeArenas.put(player.getUuid(), active);

        player.setInstance(arenaInstance, spawnOnArena).thenRun(() -> {
            refreshPlayerPermissionsAfterWorldSwitch(player);
            if (!editMode) {
                updateBossBar(player, active, 1);
                scheduleWave(player, active, 1);
            }
        });
    }

    private List<Pos> collectFloorSpawns(InstanceContainer instance, List<int[]> placedBlocks) {
        List<Pos> spawns = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (int[] c : placedBlocks) {
            int x = c[0], y = c[1], z = c[2];
            long key = (((long) x) << 40) ^ (((long) y) << 20) ^ (z & 0xFFFFFL);
            if (!seen.add(key)) continue;
            if (instance.getBlock(x, y + 1, z).isAir() && instance.getBlock(x, y + 2, z).isAir()) {
                spawns.add(new Pos(x + 0.5, y + 1.0, z + 0.5));
            }
        }
        return spawns;
    }

    private void refreshPlayerPermissionsAfterWorldSwitch(Player player) {
        permissions.syncPermissionLevel(player);
        permissions.updateTabListName(player);
    }

    private void createSchematicFromSelection(Player player, String name) {
        Selection sel = selections.get(player.getUuid());
        if (sel == null || sel.pos1() == null || sel.pos2() == null || sel.instance() == null) {
            player.sendMessage(Component.text("Najpierw zaznacz POS1 i POS2 różdżką!", ACCENT_GOLD));
            return;
        }
        String cleanName = name.trim().replaceAll("[^a-zA-Z0-9_-]", "");
        int minX = Math.min(sel.pos1().blockX(), sel.pos2().blockX());
        int minY = Math.min(sel.pos1().blockY(), sel.pos2().blockY());
        int minZ = Math.min(sel.pos1().blockZ(), sel.pos2().blockZ());
        int maxX = Math.max(sel.pos1().blockX(), sel.pos2().blockX());
        int maxY = Math.max(sel.pos1().blockY(), sel.pos2().blockY());
        int maxZ = Math.max(sel.pos1().blockZ(), sel.pos2().blockZ());

        List<String> lines = new ArrayList<>();
        lines.add("#SIZE;" + (maxX - minX + 1) + ";" + (maxY - minY + 1) + ";" + (maxZ - minZ + 1));
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    Block b = sel.instance().getBlock(x, y, z);
                    if (!b.isAir()) lines.add((x - minX) + ";" + (y - minY) + ";" + (z - minZ) + ";" + serializeBlock(b));
                }
            }
        }
        try {
            Files.write(schematicsDir.resolve(cleanName + ".schemtxt"), lines, StandardCharsets.UTF_8);
            player.sendMessage(Component.text("Zapisano schemat: " + cleanName, ACCENT_GOLD));
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void saveEditedArena(Player player) {
        ActiveArena active = activeArenas.get(player.getUuid());
        if (active == null || !active.editMode) return;
        Path file = schematicsDir.resolve(active.schematicName + ".schemtxt");
        List<String> lines = new ArrayList<>();
        lines.add("#SIZE;64;64;64");
        for (int x = -8; x < 64; x++) {
            for (int y = 35; y < 104; y++) {
                for (int z = -8; z < 64; z++) {
                    Block b = active.instance.getBlock(x, y, z);
                    if (!b.isAir()) lines.add(x + ";" + (y - 40) + ";" + z + ";" + serializeBlock(b));
                }
            }
        }
        try {
            Files.write(file, lines, StandardCharsets.UTF_8);
            player.sendMessage(Component.text("Zapisano schemat " + active.schematicName, ACCENT_GOLD));
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private Path resolveSchematicFile(String rawName) {
        if (rawName == null || rawName.isBlank() || !Files.exists(schematicsDir)) return null;
        String target = rawName.trim().endsWith(".schemtxt")
                ? rawName.trim().substring(0, rawName.trim().length() - ".schemtxt".length())
                : rawName.trim();
        Path exact = schematicsDir.resolve(target + ".schemtxt");
        if (Files.exists(exact)) return exact;
        try (var stream = Files.list(schematicsDir)) {
            return stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".schemtxt"))
                    .findFirst().orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    private void cleanupArena(UUID uuid, Player player) {
        ActiveArena removed = activeArenas.remove(uuid);
        if (removed == null) return;
        if (removed.waveTask != null) removed.waveTask.cancel();
        if (removed.respawnTask != null) removed.respawnTask.cancel();
        if (player != null && player.isOnline()) player.hideBossBar(removed.bossBar);
        clearMobs(removed);
        if (removed.instance != null) {
            protectedArenaInstances.remove(removed.instance.getUuid());
            MinecraftServer.getInstanceManager().unregisterInstance(removed.instance);
        }
    }

    private List<String> listSchematics() {
        if (!Files.exists(schematicsDir)) return List.of();
        try (var stream = Files.list(schematicsDir)) {
            return stream.filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString())
                    .filter(n -> n.toLowerCase(Locale.ROOT).endsWith(".schemtxt"))
                    .map(n -> n.substring(0, n.length() - ".schemtxt".length()))
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    private boolean isWand(ItemStack stack) {
        if (stack == null || stack.isAir() || stack.material() != Material.BLAZE_ROD) return false;
        Component name = stack.get(DataComponents.CUSTOM_NAME);
        return name != null && name.toString().contains("Różdżka MobAreny");
    }

    private boolean checkAdmin(CommandSender sender) {
        if (permissions.hasPermission(sender, "*") || permissions.hasPermission(sender, "server.mobarena.admin")) return true;
        sender.sendMessage(Component.text("Brak uprawnień!", ACCENT_GOLD));
        return false;
    }

    private String serializeBlock(Block block) {
        Map<String, String> props = block.properties();
        if (props == null || props.isEmpty()) return block.name();
        StringJoiner sj = new StringJoiner(",");
        for (var e : props.entrySet()) sj.add(e.getKey() + "=" + e.getValue());
        return block.name() + "[" + sj + "]";
    }

    private Block deserializeBlock(String raw) {
        int bracket = raw.indexOf('[');
        if (bracket < 0) return Objects.requireNonNullElse(Block.fromKey(raw), Block.STONE);
        Block base = Objects.requireNonNullElse(Block.fromKey(raw.substring(0, bracket)), Block.STONE);
        String propsPart = raw.substring(bracket + 1, raw.endsWith("]") ? raw.length() - 1 : raw.length());
        if (propsPart.isEmpty()) return base;
        Map<String, String> props = new HashMap<>();
        for (String pair : propsPart.split(",")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2) props.put(kv[0], kv[1]);
        }
        return base.withProperties(props);
    }
}