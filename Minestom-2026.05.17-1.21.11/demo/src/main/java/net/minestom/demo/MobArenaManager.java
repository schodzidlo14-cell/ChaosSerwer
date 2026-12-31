package net.minestom.demo;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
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
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityCreature;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.entity.metadata.display.ItemDisplayMeta;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.entity.EntityDamageEvent;
import net.minestom.server.event.inventory.InventoryClickEvent;
import net.minestom.server.event.inventory.InventoryCloseEvent;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.block.Block;
import net.minestom.server.inventory.Inventory;
import net.minestom.server.inventory.InventoryType;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.particle.Particle;
import net.minestom.server.sound.SoundEvent;
import net.minestom.server.timer.Task;
import net.minestom.server.utils.time.TimeUnit;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ThreadLocalRandom;

public final class MobArenaManager {

    private static final TextColor ACCENT_GOLD = TextColor.color(0xF59E0B);
    private static final TextColor ACCENT_GREEN = TextColor.color(0x22C55E);
    private static final TextColor ACCENT_RED = TextColor.color(0xEF4444);
    private static final TextColor TEXT_PRIMARY = TextColor.color(0xF8FAFC);
    private static final TextColor TEXT_MUTED = TextColor.color(0x94A3B8);

    private static final int MAX_LIVES = 3;
    private static final int MAX_TEAM_SIZE = 5;
    private static final double HP_MULTIPLIER_PER_EXTRA_PLAYER = 1.7;
    private static final int SPECTATOR_RESPAWN_SECONDS = 3;
    // Gracz poniżej tej wysokości wraca na podłogę areny
    private static final double VOID_Y_THRESHOLD = 0.0;
    // Mob, który spadnie poniżej tej wysokości, wraca na podłogę areny
    private static final double MOB_RETURN_Y = 0.0;
    // Poziom gracza (XP z mobów): max poziom i bazowy koszt pierwszego awansu
    private static final int PLAYER_MAX_LEVEL = 25;
    private static final int PLAYER_XP_BASE_COST = 20;
    // Maksymalne HP gracza; wyświetlane w pasku HP (vanillowe serca są ukryte w resource packu)
    private static final double PLAYER_MAX_HP = 100.0;
    private static final double MOB_DAMAGE_MULTIPLIER = 2.5;
    private static final long LEAVE_CONFIRM_TIMEOUT_MS = 10_000L;
    private static final long MOB_ATTACK_COOLDOWN_MS = 1_150L;
    private static final long RANGED_COOLDOWN_MS = 2_100L;
    private static final long POST_HIT_CHASE_DELAY_MS = 250L;
    private static final double MOB_MOVE_SPEED_BLOCKS_PER_SEC = 3.2;
    private static final double MOB_JUMP_SPEED_BLOCKS_PER_SEC = 6.5;
    private static final double MOB_GRAVITY_PER_TICK = 0.8;
    private static final double MOB_ATTR_SPEED = 0.20;

    private static final String MODEL_LEVEL_SKULL = "mobarena:level_skull";
    private static final String MODEL_LEVEL_BOSS = "mobarena:level_boss";
    private static final String MODEL_PLAY_BUTTON = "mobarena:play_button";
    private static final String MODEL_SEARCH_LENS = "mobarena:search_lens";
    private static final String MODEL_COIN = "mobarena:coin";

    private static final double COIN_MAGNET_RANGE = 5.0;
    private static final double COIN_PICKUP_RANGE = 1.15;
    private static final double COIN_GRAVITY_PER_TICK = 0.042;
    private static final long COIN_ANIM_DELAY_MS = 2_000L;
    private static final int COIN_ANIM_DRAIN_TICKS = 30;
    private static final int COIN_MAGNET_DELAY_TICKS = 10;
    private static final double COIN_REST_HEIGHT = 0.2;
    private static final double COIN_BOUNCE_RESTITUTION = 0.25;
    private static final double COIN_BOUNCE_MIN_SPEED = 0.12;
    private static final double COIN_GROUND_FRICTION = 0.6;

    // Skrzynia: faza drgania, moment otwarcia, limity oczekiwania na zebranie nagród
    private static final int CHEST_OPEN_TICK = 25;
    private static final int CHEST_FINISH_MIN_TICK = 40;
    private static final int CHEST_MAX_WAIT_TICKS = 20 * 45;
    private static final int CHEST_FAILSAFE_SECONDS = 60;
    private static final double REWARD_PICKUP_RANGE = 2.0;

    private static final Key HUD_FONT_KEY = Key.key("mobarena:hud");
    private static final String COIN_HUD_GLYPH = "\uE001";
    private static final String NEG_LEFT_HUD = "\uF010\uF011\uF012\uF013\uF014";
    private static final String NEG_TO_COIN_SLOT = "\uF020";
    // Panel HP (po prawej od monet) i przesunięcie do jego slotu na tekst
    private static final String HP_PANEL_GLYPH = "\uE002";
    private static final String NEG_TO_HP_SLOT = "\uF022";
    // Odstęp między blokiem monet (lewy brzeg) a panelem HP (prawy brzeg) i ogon wyrównujący
    private static final String HUD_GAP_GLYPH = "\uE003\uE004";
    // Ujemny odstęp przed monetami: przesuwa tylko monety w lewo (w parze z szerszym odstępem)
    private static final String NEG_COIN_EDGE = "\uF040";
    // Panel energii pod paskiem monet/HP, po prawej (ta sama prawa krawędź co HP)
    private static final String ENERGY_PANEL_GLYPH = "\uE007";
    private static final String ENERGY_GAP_GLYPH = "\uE008\uE009";
    private static final String HUD_TAIL_GLYPH = "\uE006";
    // Stała szerokość pól (w znakach 6 px): dzięki temu nic się nie przesuwa przy zmianie liczby
    private static final int HUD_COUNT_CHARS = 5;
    private static final int HUD_HP_CHARS = 7;
    private static final String NEG_BACK_DELTA = "\uF021";

    private static final String GUI_LOBBY_TITLE = "MobArena • Lobby";
    private static final String GUI_SELECT_LEVEL_TITLE = "MobArena • Wybór poziomu";
    private static final String GUI_INVITE_TITLE = "MobArena • Drużyna";
    private static final String GUI_EDIT_LEVEL_PREFIX = "Edytor • Level ";

    private static final int[] LOBBY_LEVEL_SLOTS = {2, 3, 4, 5, 6};
    private static final int LOBBY_CENTER_LEVEL_SLOT = 4;
    private static final int LOBBY_START_SLOT = 13;
    private static final int LOBBY_LEADER_SLOT = 22;
    private static final int[] LOBBY_MEMBER_SLOTS = {29, 33, 36, 44};

    public enum MobPreset {
        ZOMBIE("zombie", "Zombie", EntityType.ZOMBIE, Material.ZOMBIE_HEAD, 20.0, 3.0, Role.MELEE),
        SKELETON_WARRIOR("skeleton_warrior", "Szkielet Wojownik", EntityType.SKELETON, Material.IRON_SWORD, 22.0, 4.5, Role.MELEE_SWORD),
        SKELETON_ARCHER("skeleton_archer", "Szkielet Łucznik", EntityType.SKELETON, Material.BOW, 18.0, 4.0, Role.RANGED_BOW),
        PHANTOM_SPECTER("phantom", "Widmo", EntityType.PHANTOM, Material.PHANTOM_MEMBRANE, 24.0, 5.0, Role.FLYING_SWOOP),
        SPIDER("spider", "Pająk", EntityType.SPIDER, Material.SPIDER_EYE, 18.0, 3.5, Role.MELEE),
        CREEPER("creeper", "Creeper", EntityType.CREEPER, Material.CREEPER_HEAD, 20.0, 7.0, Role.MELEE),
        HUSK("husk", "Husk", EntityType.HUSK, Material.SAND, 24.0, 3.8, Role.MELEE),
        STRAY("stray", "Stray Łucznik", EntityType.STRAY, Material.TIPPED_ARROW, 20.0, 4.2, Role.RANGED_BOW),
        WITHER_BOSS("wither_skeleton", "Wither Widmo", EntityType.WITHER_SKELETON, Material.WITHER_SKELETON_SKULL, 60.0, 7.5, Role.MELEE_SWORD);

        enum Role { MELEE, MELEE_SWORD, RANGED_BOW, FLYING_SWOOP }

        // XP za zabicie na poziomie mobu 1 (na poziomie n: floor(base * 1.5^(n-1)))
        int baseXp() {
            return switch (this) {
                case ZOMBIE -> 15;
                case SKELETON_WARRIOR -> 25;
                case SKELETON_ARCHER -> 20;
                case PHANTOM_SPECTER -> 22;
                case SPIDER -> 14;
                case CREEPER -> 24;
                case HUSK -> 16;
                case STRAY -> 20;
                case WITHER_BOSS -> 120;
            };
        }

        final String id;
        final String label;
        final EntityType entityType;
        final Material icon;
        final double baseHp;
        final double baseDamage;
        final Role role;

        MobPreset(String id, String label, EntityType entityType, Material icon, double baseHp, double baseDamage, Role role) {
            this.id = id;
            this.label = label;
            this.entityType = entityType;
            this.icon = icon;
            this.baseHp = baseHp;
            this.baseDamage = baseDamage;
            this.role = role;
        }

        static MobPreset fromKey(String raw) {
            if (raw == null) return null;
            String clean = raw.trim().toLowerCase(Locale.ROOT).replace("minecraft:", "");
            for (MobPreset p : values()) {
                if (p.id.equals(clean) || p.entityType.key().value().equals(clean)) return p;
            }
            return null;
        }
    }

    private record MobEntry(MobPreset preset, int count, int mobLevel) {}
    private record RewardEntry(Material material, int amount) {}
    private record Selection(Instance instance, Point pos1, Point pos2) {}

    private static final class CoinDrop {
        final Entity display;
        Pos pos;
        Vec vel;
        final long value;
        int bouncesLeft;
        int settleTicks;
        boolean magnet;
        int ageTicks;

        CoinDrop(Entity display, Pos pos, Vec vel, long value, int bouncesLeft) {
            this.display = display;
            this.pos = pos;
            this.vel = vel;
            this.value = value;
            this.bouncesLeft = bouncesLeft;
        }
    }

    private static final class FloatingReward {
        final Entity display;
        final RewardEntry reward;
        Pos pos;
        Vec vel;
        boolean launched = false;
        int ageTicks = 0;

        FloatingReward(Entity display, RewardEntry reward, Pos pos, Vec vel) {
            this.display = display;
            this.reward = reward;
            this.pos = pos;
            this.vel = vel;
        }
    }

    private static final class CoinAnimState {
        long pendingDelta = 0L;
        long lastChangeMs = 0L;
        boolean draining = false;
        long drainStep = 1L;
        int drainTicksLeft = 0;
    }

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

    private static final class SpawnedMob {
        final EntityCreature entity;
        final MobPreset preset;
        final int mobLevel;
        final double damage;

        SpawnedMob(EntityCreature entity, MobPreset preset, int mobLevel, double damage) {
            this.entity = entity;
            this.preset = preset;
            this.mobLevel = mobLevel;
            this.damage = damage;
        }
    }

    private static final class ActiveArena {
        final InstanceContainer instance;
        final String schematicName;
        final boolean editMode;
        final Pos arenaCenter;
        final List<Pos> floorSpawns;
        final List<SpawnedMob> mobs = Collections.synchronizedList(new ArrayList<>());
        final List<CoinDrop> coinDrops = Collections.synchronizedList(new ArrayList<>());
        final List<FloatingReward> floatingRewards = Collections.synchronizedList(new ArrayList<>());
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
        long coins = 0L;
        boolean waveInProgress = false;
        boolean waveSpawning = false;
        boolean levelCompleted = false;
        boolean respawningPlayer = false;
        long spawnGraceUntilMs = 0L;

        // Skrzynia nagrody na środku areny (prawdziwy Block.CHEST)
        boolean waitingForChest = false;
        boolean chestTriggered = false;
        Pos chestPos = null;
        boolean finishing = false;
        int chestCoinsToRelease = 0;
        int voidTicks = 0;

        Task waveTask;
        Task respawnTask;
        Task chestTask;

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

    private static final class WaveConfig {
        final Map<String, MobEntry> mobs = new LinkedHashMap<>();
    }

    private static final class LevelConfig {
        final int level;
        boolean bossLevel = false;
        int wavesCount = 3;
        double coinMultiplier = 1.0;
        long chestMinCoins = 250L;
        long chestMaxCoins = 350L;
        final List<RewardEntry> rewards = new ArrayList<>();
        final Map<Integer, WaveConfig> waves = new ConcurrentSkipListMap<>();

        LevelConfig(int level) {
            this.level = level;
        }

        WaveConfig wave(int waveNumber) {
            int w = Math.max(1, waveNumber);
            if (w > wavesCount) wavesCount = w;
            return waves.computeIfAbsent(w, k -> new WaveConfig());
        }
    }

    private enum GuiMode {
        LOBBY,
        SELECT_LEVEL,
        INVITE_PLAYERS,
        EDIT_LEVEL
    }

    private record GuiSession(GuiMode mode, int level, int wave) {}

    private final Path schematicsDir;
    private final Path levelsFile;
    private final Path profilesDir;
    private final PermissionManager permissions;
    private final SpawnWarpManager spawnWarpManager;

    private final Map<UUID, Selection> selections = new ConcurrentHashMap<>();
    private final Map<UUID, ActiveArena> activeArenas = new ConcurrentHashMap<>();
    private final Map<UUID, Party> partiesByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> pendingInvites = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> unlockedLevels = new ConcurrentHashMap<>();
    private final Map<UUID, Set<Integer>> completedLevels = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> carouselOffsets = new ConcurrentHashMap<>();
    private final Map<UUID, Long> leaveConfirmations = new ConcurrentHashMap<>();
    private final Map<UUID, Long> totalCoins = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> playerLevels = new ConcurrentHashMap<>();
    private final Map<UUID, BossBar> energyBars = new ConcurrentHashMap<>();
    private final Map<UUID, Long> playerXpInLevel = new ConcurrentHashMap<>();
    private final Map<UUID, CoinAnimState> coinAnims = new ConcurrentHashMap<>();
    private final Map<UUID, BossBar> spacerCoinBars = new ConcurrentHashMap<>();
    private final Map<UUID, BossBar> persistentCoinBars = new ConcurrentHashMap<>();
    private final Set<UUID> protectedArenaInstances = ConcurrentHashMap.newKeySet();
    private final Map<Integer, LevelConfig> levels = new ConcurrentSkipListMap<>();
    private final Map<UUID, GuiSession> openGuis = new ConcurrentHashMap<>();

    public MobArenaManager(Path schematicsDir, PermissionManager permissions, SpawnWarpManager spawnWarpManager) {
        this.schematicsDir = schematicsDir.toAbsolutePath().normalize();
        Path parent = this.schematicsDir.getParent();
        Path baseDir = (parent != null ? parent : this.schematicsDir);
        this.levelsFile = baseDir.resolve("mobarena_levels.txt");
        this.profilesDir = baseDir.resolve("playerdata").resolve("profiles");
        this.permissions = permissions;
        this.spawnWarpManager = spawnWarpManager;
        try {
            Files.createDirectories(this.schematicsDir);
            Files.createDirectories(this.profilesDir);
        } catch (Exception e) {
            e.printStackTrace();
        }
        loadLevels();
        if (levels.isEmpty()) {
            initDefaultLevels();
            saveLevels();
        }
        startAiLoop();
        startHpBarLoop();
    }

    // --- Publiczne API pod zapis / sklep / inne systemy ---

    public long getCoins(UUID uuid) {
        CoinAnimState anim = coinAnims.get(uuid);
        long pending = anim != null ? anim.pendingDelta : 0L;
        return totalCoins.getOrDefault(uuid, 0L) + pending;
    }

    public Set<Integer> getCompletedLevels(UUID uuid) {
        return completedLevels.getOrDefault(uuid, Set.of());
    }

    public boolean spendCoins(Player player, long amount) {
        if (amount <= 0L) return true;
        flushCoinAnimation(player.getUuid());
        long cur = totalCoins.getOrDefault(player.getUuid(), 0L);
        if (cur < amount) return false;
        queueCoinDelta(player, null, -amount);
        savePlayerProfile(player.getUuid());
        return true;
    }

    public void saveAllProfiles() {
        for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            flushCoinAnimation(p.getUuid());
            savePlayerProfile(p.getUuid());
        }
    }

    public void flushCoinAnimation(UUID uuid) {
        CoinAnimState state = coinAnims.remove(uuid);
        if (state != null && state.pendingDelta != 0L) {
            totalCoins.merge(uuid, state.pendingDelta, Long::sum);
        }
    }

    public void savePlayerProfile(UUID uuid) {
        try {
            Files.createDirectories(profilesDir);
            long coins = totalCoins.getOrDefault(uuid, 0L);
            int unlocked = getUnlockedLevel(uuid);
            Set<Integer> done = completedLevels.getOrDefault(uuid, Set.of());
            String doneCsv = done.stream().sorted().map(String::valueOf).reduce((a, b) -> a + "," + b).orElse("");

            List<String> lines = List.of(
                    "coins=" + coins,
                    "playerlevel=" + playerLevels.getOrDefault(uuid, 1),
                    "playerxp=" + playerXpInLevel.getOrDefault(uuid, 0L),
                    "unlocked=" + unlocked,
                    "completed=" + doneCsv
            );
            Path target = profilesDir.resolve(uuid + ".profile");
            Path tmp = profilesDir.resolve(uuid + ".profile.tmp");
            Files.write(tmp, lines, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public void loadPlayerProfile(UUID uuid) {
        Path file = profilesDir.resolve(uuid + ".profile");
        if (!Files.exists(file)) return;
        try {
            Set<Integer> done = ConcurrentHashMap.newKeySet();
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.startsWith("coins=")) {
                    totalCoins.put(uuid, Long.parseLong(line.substring("coins=".length()).trim()));
                } else if (line.startsWith("playerlevel=")) {
                    playerLevels.put(uuid, Math.max(1, Math.min(PLAYER_MAX_LEVEL, Integer.parseInt(line.substring("playerlevel=".length()).trim()))));
                } else if (line.startsWith("playerxp=")) {
                    playerXpInLevel.put(uuid, Math.max(0L, Long.parseLong(line.substring("playerxp=".length()).trim())));
                } else if (line.startsWith("unlocked=")) {
                    unlockedLevels.put(uuid, Math.max(1, Integer.parseInt(line.substring("unlocked=".length()).trim())));
                } else if (line.startsWith("completed=")) {
                    String raw = line.substring("completed=".length()).trim();
                    if (!raw.isEmpty()) {
                        for (String part : raw.split(",")) {
                            done.add(Integer.parseInt(part.trim()));
                        }
                    }
                }
            }
            completedLevels.put(uuid, done);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    // --- HUD & formatowanie ---

    public static String formatCompactCoins(long amount) {
        if (amount < 0) return "-" + formatCompactCoins(Math.abs(amount));
        if (amount < 1_000L) return Long.toString(amount);
        if (amount < 10_000L) return formatTruncatedUnit(amount, 1_000L, "k");
        if (amount < 1_000_000L) return (amount / 1_000L) + "k";
        if (amount < 10_000_000L) return formatTruncatedUnit(amount, 1_000_000L, "m");
        return (amount / 1_000_000L) + "m";
    }

    private static String formatTruncatedUnit(long amount, long unit, String suffix) {
        long whole = amount / unit;
        long tenth = (amount % unit) / (unit / 10L);
        return tenth == 0L ? whole + suffix : whole + "," + tenth + suffix;
    }

    private static String formatCoinSlots(long amount) {
        if (amount < 0) return "-" + formatCoinSlots(Math.abs(amount));
        if (amount < 1_000L) return String.format(Locale.ROOT, "%03d", amount);
        return formatCompactCoins(amount);
    }

    // Koszt awansu z poziomu `level` na `level+1`: 20, potem każdy kolejny = poprzedni * 1.5 (zaokr. w dół)
    private static int xpToNextLevel(int level) {
        int cost = PLAYER_XP_BASE_COST;
        for (int l = 1; l < level; l++) cost = (int) Math.floor(cost * 1.5);
        return cost;
    }

    // XP za zabicie moba: baza * 1.5 za każdy poziom moba powyżej pierwszego (zaokr. w dół)
    private static int xpForKill(MobPreset preset, int mobLevel) {
        return (int) Math.floor(preset.baseXp() * Math.pow(1.5, Math.max(1, mobLevel) - 1));
    }

    private void applyXpBar(Player player) {
        UUID uuid = player.getUuid();
        int level = playerLevels.getOrDefault(uuid, 1);
        long xp = playerXpInLevel.getOrDefault(uuid, 0L);
        float progress = level >= PLAYER_MAX_LEVEL ? 1f : (float) xp / xpToNextLevel(level);
        player.setLevel(level);
        player.setExp(Math.max(0f, Math.min(1f, progress)));
    }

    private void addPlayerXp(Player player, int amount) {
        if (amount <= 0) return;
        UUID uuid = player.getUuid();
        int level = playerLevels.getOrDefault(uuid, 1);
        long xp = playerXpInLevel.getOrDefault(uuid, 0L) + amount;
        boolean leveled = false;

        while (level < PLAYER_MAX_LEVEL && xp >= xpToNextLevel(level)) {
            xp -= xpToNextLevel(level);
            level++;
            leveled = true;
        }
        if (level >= PLAYER_MAX_LEVEL) xp = 0;

        playerLevels.put(uuid, level);
        playerXpInLevel.put(uuid, xp);
        applyXpBar(player);

        if (leveled) {
            showTitle(player,
                    Component.text("POZIOM " + level, ACCENT_GOLD, TextDecoration.BOLD),
                    Component.text("Awans poziomu gracza!", TEXT_PRIMARY),
                    2);
            player.playSound(Sound.sound(SoundEvent.ENTITY_PLAYER_LEVELUP, Sound.Source.PLAYER, 1.0f, 1.0f));
        }
        savePlayerProfile(uuid);
    }

    private void updateHpBar(Player player) {
        BossBar bar = persistentCoinBars.get(player.getUuid());
        if (bar == null) return;
        bar.name(buildHudComponent(player, totalCoins.getOrDefault(player.getUuid(), 0L)));
    }

    private void startHpBarLoop() {
        MinecraftServer.getSchedulerManager().buildTask(() -> {
            for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
                updateHpBar(p);
                updateEnergyBar(p);
            }
        }).repeat(2, TimeUnit.SERVER_TICK).schedule();
    }

    // Licznik monet bez zmiany salda (zmiana nie jest wyświetlana w HUD-zie)
    private static String padFixed(String s, int width) {
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() < width) sb.append('\uE0B0'); // własny pusty glif 6 px, nie spacja
        return sb.toString();
    }

    // Lewy brzeg: monety. Prawy brzeg: HP (lustrzany panel). Oba pola mają stałą szerokość.
    // Panel energii: aktualna/maks po lewej w slocie, piorun po prawej (lustro HP)
    private static Component buildEnergyComponent(Player player) {
        double cur = Math.max(0.0, Math.min(EnergySystem.MAX, EnergySystem.INSTANCE.get(player.getUuid())));
        String text = padFixed(formatCompactCoins((long) Math.ceil(cur)) + "/" + formatCompactCoins((long) EnergySystem.MAX), HUD_HP_CHARS);
        return Component.text(ENERGY_GAP_GLYPH, NamedTextColor.WHITE).font(HUD_FONT_KEY)
                .append(Component.text(ENERGY_PANEL_GLYPH, NamedTextColor.WHITE).font(HUD_FONT_KEY))
                .append(Component.text(NEG_TO_HP_SLOT, NamedTextColor.WHITE).font(HUD_FONT_KEY))
                .append(Component.text(text, NamedTextColor.WHITE).font(HUD_FONT_KEY))
                .append(Component.text(HUD_TAIL_GLYPH, NamedTextColor.WHITE).font(HUD_FONT_KEY));
    }

    private void updateEnergyBar(Player player) {
        BossBar bar = energyBars.get(player.getUuid());
        if (bar != null) bar.name(buildEnergyComponent(player));
    }

    private static Component buildHudComponent(Player player, long coins) {
        double max = Math.max(1.0, player.getAttributeValue(Attribute.MAX_HEALTH));
        double hp = Math.max(0.0, Math.min(max, player.getHealth()));
        String count = padFixed(formatCoinSlots(coins), HUD_COUNT_CHARS);
        String hpText = padFixed(formatCompactCoins((long) Math.ceil(hp)) + "/" + formatCompactCoins((long) max), HUD_HP_CHARS);
        return Component.text(NEG_COIN_EDGE, NamedTextColor.WHITE).font(HUD_FONT_KEY)
                .append(Component.text(COIN_HUD_GLYPH, NamedTextColor.WHITE).font(HUD_FONT_KEY))
                .append(Component.text(NEG_TO_COIN_SLOT, NamedTextColor.WHITE).font(HUD_FONT_KEY))
                .append(Component.text(count, NamedTextColor.WHITE).font(HUD_FONT_KEY))
                .append(Component.text(HUD_GAP_GLYPH, NamedTextColor.WHITE).font(HUD_FONT_KEY))
                .append(Component.text(HP_PANEL_GLYPH, NamedTextColor.WHITE).font(HUD_FONT_KEY))
                .append(Component.text(NEG_TO_HP_SLOT, NamedTextColor.WHITE).font(HUD_FONT_KEY))
                .append(Component.text(hpText, NamedTextColor.WHITE).font(HUD_FONT_KEY))
                .append(Component.text(HUD_TAIL_GLYPH, NamedTextColor.WHITE).font(HUD_FONT_KEY));
    }

    public void registerPlayerHud(Player player) {
        loadPlayerProfile(player.getUuid());
        applyXpBar(player);
        player.getAttribute(Attribute.MAX_HEALTH).setBaseValue(PLAYER_MAX_HP);
        long balance = totalCoins.getOrDefault(player.getUuid(), 0L);
        CoinAnimState anim = coinAnims.get(player.getUuid());
        long pendingDelta = anim != null ? anim.pendingDelta : 0L;

        BossBar spacer = spacerCoinBars.computeIfAbsent(player.getUuid(), id ->
                BossBar.bossBar(Component.empty(), 0.0f, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS));
        spacer.progress(0.0f);

        BossBar bar = persistentCoinBars.computeIfAbsent(player.getUuid(), id ->
                BossBar.bossBar(buildHudComponent(player, balance), 1.0f, BossBar.Color.BLUE, BossBar.Overlay.NOTCHED_6));
        bar.name(buildHudComponent(player, balance));
        bar.progress(1.0f);

        BossBar energyBar = energyBars.computeIfAbsent(player.getUuid(), id ->
                BossBar.bossBar(buildEnergyComponent(player), 1.0f, BossBar.Color.BLUE, BossBar.Overlay.NOTCHED_6));
        energyBar.name(buildEnergyComponent(player));

        ActiveArena active = activeArenas.get(player.getUuid());
        showOrderedHud(player, active);
    }

    private void syncPersistentCoinHud(Player player) {
        long balance = totalCoins.getOrDefault(player.getUuid(), 0L);
        CoinAnimState anim = coinAnims.get(player.getUuid());
        long pendingDelta = anim != null ? anim.pendingDelta : 0L;

        BossBar bar = persistentCoinBars.get(player.getUuid());
        if (bar == null) {
            registerPlayerHud(player);
            return;
        }
        bar.name(buildHudComponent(player, balance));
        bar.progress(1.0f);
    }

    private void showOrderedHud(Player player, ActiveArena activeOrNull) {
        BossBar spacer = spacerCoinBars.get(player.getUuid());
        BossBar coinBar = persistentCoinBars.get(player.getUuid());
        if (coinBar == null) {
            registerPlayerHud(player);
            coinBar = persistentCoinBars.get(player.getUuid());
            spacer = spacerCoinBars.get(player.getUuid());
        }

        BossBar energyBar = energyBars.get(player.getUuid());
        if (spacer != null) player.hideBossBar(spacer);
        if (coinBar != null) player.hideBossBar(coinBar);
        if (energyBar != null) player.hideBossBar(energyBar);

        if (activeOrNull != null && !activeOrNull.editMode) {
            player.showBossBar(activeOrNull.bossBar);
        } else if (spacer != null) {
            player.showBossBar(spacer);
        }
        if (coinBar != null) player.showBossBar(coinBar);
        if (energyBar != null) player.showBossBar(energyBar);
    }

    // --- Monety (ItemDisplay) + animacja +22 / -15 ---

    private void spawnMobCoins(ActiveArena active, Pos origin, double levelMultiplier) {
        int count = ThreadLocalRandom.current().nextInt(3, 5); // 3-4
        List<Long> values = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long baseVal = ThreadLocalRandom.current().nextInt(2, 4); // 2-3
            values.add(Math.max(1L, Math.round(baseVal * levelMultiplier)));
        }
        spawnCoinBurst(active, origin.add(0, 0.65, 0), values, 0.10, 0.22, 0.24, 0.38);
    }

    private void spawnExactChestCoins(ActiveArena active, Pos origin, long totalBudget) {
        long clamped = Math.max(0L, totalBudget);
        if (clamped == 0L) return;

        int pieces = (int) Math.min(28L, Math.max(10L, clamped / 14L));
        List<Long> chunks = new ArrayList<>(pieces);
        long remaining = clamped;

        for (int i = 0; i < pieces - 1; i++) {
            long maxPart = Math.max(1L, remaining - (pieces - 1 - i));
            long cap = Math.min(maxPart, Math.max(8L, clamped / 6L));
            long part = ThreadLocalRandom.current().nextLong(1L, cap + 1L);
            chunks.add(part);
            remaining -= part;
        }
        chunks.add(remaining);
        Collections.shuffle(chunks, ThreadLocalRandom.current());

        // Fontanna: wyrzut w górę i lekko na boki, monety opadają wokół skrzyni
        spawnCoinBurst(active, origin.add(0, 1.2, 0), chunks, 0.05, 0.14, 0.36, 0.55);
    }

    private void spawnCoinBurst(ActiveArena active, Pos origin, List<Long> values,
                                double minSpeed, double maxSpeed, double minVy, double maxVy) {
        ItemStack coinItem = ItemStack.builder(Material.GOLD_NUGGET)
                .set(DataComponents.ITEM_MODEL, MODEL_COIN)
                .build();

        for (long val : values) {
            Entity display = new Entity(EntityType.ITEM_DISPLAY);
            display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setItemStack(coinItem);
                meta.setScale(new Vec(0.55, 0.55, 0.55));
                meta.setTransformationInterpolationDuration(2);
                meta.setPosRotInterpolationDuration(2);
            });

            double angle = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2);
            double speed = ThreadLocalRandom.current().nextDouble(minSpeed, maxSpeed);
            double vy = ThreadLocalRandom.current().nextDouble(minVy, maxVy);
            int bounces = ThreadLocalRandom.current().nextInt(0, 2); // 0-1: najwyżej jedno lekkie odbicie

            Pos start = origin;
            display.setInstance(active.instance, start);
            active.coinDrops.add(new CoinDrop(
                    display,
                    start,
                    new Vec(Math.cos(angle) * speed, vy, Math.sin(angle) * speed),
                    val,
                    bounces
            ));
        }
    }

    // Wysokość podłogi pod punktem (górna powierzchnia najwyższego bloku pod nim)
    private static double findCoinFloorY(Instance instance, double x, double y, double z) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        int by = (int) Math.floor(y);
        for (int k = by; k >= by - 8; k--) {
            Block b = instance.getBlock(bx, k, bz);
            if (b.isSolid() || b.id() == Block.CHEST.id()) return k + 1.0;
        }
        return by - 8.0;
    }

    private void tickCoinDrops(Player player, ActiveArena active) {
        if (active.coinDrops.isEmpty()) return;

        // Monety ze skrzyni lecą do gracza pojedynczo, po jednej na tick
        if (active.chestCoinsToRelease > 0) {
            synchronized (active.coinDrops) {
                for (CoinDrop d : active.coinDrops) {
                    if (!d.magnet) {
                        d.magnet = true;
                        break;
                    }
                }
            }
            active.chestCoinsToRelease--;
        }

        Pos playerPos = player.getPosition().add(0, 1.0, 0);
        List<CoinDrop> toRemove = new ArrayList<>();

        synchronized (active.coinDrops) {
            for (CoinDrop drop : active.coinDrops) {
                drop.ageTicks++;
                if (drop.ageTicks > 20 * 30) {
                    drop.display.remove();
                    toRemove.add(drop);
                    continue;
                }

                // Moneta, która spadła poniżej Y 0, wraca na podłogę areny
                if (drop.pos.y() < MOB_RETURN_Y) {
                    List<Pos> pool = active.floorSpawns.isEmpty() ? List.of(active.arenaCenter) : active.floorSpawns;
                    Pos target = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
                    drop.pos = new Pos(target.x(), target.y() + COIN_REST_HEIGHT, target.z());
                    drop.vel = Vec.ZERO;
                    drop.settleTicks = 0;
                    drop.display.teleport(drop.pos);
                    continue;
                }

                double dx = playerPos.x() - drop.pos.x();
                double dy = playerPos.y() - drop.pos.y();
                double dz = playerPos.z() - drop.pos.z();
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);

                // Magnes dopiero, gdy moneta już leży i gracz jest w zasięgu
                if (!drop.magnet && drop.settleTicks >= COIN_MAGNET_DELAY_TICKS && dist <= COIN_MAGNET_RANGE) {
                    drop.magnet = true;
                }

                if (drop.magnet) {
                    double pull = Math.min(0.50, Math.max(0.18, 1.15 / Math.max(0.5, dist)));
                    drop.pos = drop.pos.add((dx / dist) * pull, (dy / dist) * pull, (dz / dist) * pull);
                    drop.display.teleport(drop.pos.withYaw((drop.ageTicks * 18f) % 360f));

                    if (dist <= COIN_PICKUP_RANGE) {
                        drop.display.remove();
                        toRemove.add(drop);
                        float pitch = 1.05f + ThreadLocalRandom.current().nextFloat() * 0.35f;
                        player.playSound(Sound.sound(SoundEvent.ENTITY_EXPERIENCE_ORB_PICKUP, Sound.Source.PLAYER, 0.7f, pitch));
                        queueCoinDelta(player, active, drop.value);
                    }
                    continue;
                }

                // Fizyka: grawitacja, lądowanie na podłodze, co najwyżej jedno lekkie odbicie, potem tarcie.
                // Na ziemi pozycja jest ustawiana dokładnie na wysokość spoczynku, więc moneta nie drga.
                Vec vel = drop.vel.add(0, -COIN_GRAVITY_PER_TICK, 0);
                Pos next = drop.pos.add(vel);
                double floorY = findCoinFloorY(active.instance, next.x(), next.y(), next.z());
                double restY = floorY + COIN_REST_HEIGHT;

                if (next.y() <= restY) {
                    double impact = -vel.y();
                    next = new Pos(next.x(), restY, next.z());
                    if (drop.bouncesLeft > 0 && impact > COIN_BOUNCE_MIN_SPEED) {
                        drop.bouncesLeft--;
                        vel = new Vec(vel.x() * COIN_GROUND_FRICTION, impact * COIN_BOUNCE_RESTITUTION, vel.z() * COIN_GROUND_FRICTION);
                        drop.settleTicks = 0;
                    } else {
                        vel = new Vec(vel.x() * COIN_GROUND_FRICTION, 0, vel.z() * COIN_GROUND_FRICTION);
                        drop.settleTicks++;
                    }
                } else {
                    drop.settleTicks = 0;
                }

                drop.vel = vel;
                drop.pos = next;
                float yaw = drop.settleTicks > 0 ? 0f : (drop.ageTicks * 12f) % 360f;
                drop.display.teleport(drop.pos.withYaw(yaw));
            }
            active.coinDrops.removeAll(toRemove);
        }
    }

    public void queueCoinDelta(Player player, ActiveArena activeOrNull, long delta) {
        if (delta == 0L) return;
        CoinAnimState state = coinAnims.computeIfAbsent(player.getUuid(), id -> new CoinAnimState());
        state.pendingDelta += delta;
        state.lastChangeMs = System.currentTimeMillis();
        state.draining = false;

        if (activeOrNull != null && delta > 0) {
            activeOrNull.coins += delta;
        }
        syncPersistentCoinHud(player);
    }

    private void tickCoinAnimations() {
        long now = System.currentTimeMillis();
        for (var entry : new ArrayList<>(coinAnims.entrySet())) {
            UUID uuid = entry.getKey();
            CoinAnimState state = entry.getValue();
            if (state.pendingDelta == 0L) continue;

            Player player = MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                    .filter(p -> p.getUuid().equals(uuid)).findFirst().orElse(null);
            if (player == null || !player.isOnline()) continue;

            if (!state.draining) {
                if (now - state.lastChangeMs >= COIN_ANIM_DELAY_MS) {
                    state.draining = true;
                    state.drainTicksLeft = COIN_ANIM_DRAIN_TICKS;
                    long abs = Math.abs(state.pendingDelta);
                    state.drainStep = Math.max(1L, (long) Math.ceil((double) abs / COIN_ANIM_DRAIN_TICKS));
                } else {
                    syncPersistentCoinHud(player);
                }
                continue;
            }

            long abs = Math.abs(state.pendingDelta);
            long step = Math.min(abs, state.drainStep);
            long signedStep = state.pendingDelta > 0 ? step : -step;

            state.pendingDelta -= signedStep;
            totalCoins.merge(uuid, signedStep, Long::sum);
            syncPersistentCoinHud(player);

            float pitch = signedStep > 0 ? 1.35f : 0.85f;
            player.playSound(Sound.sound(SoundEvent.BLOCK_NOTE_BLOCK_HAT, Sound.Source.PLAYER, 0.25f, pitch));

            if (state.pendingDelta == 0L) {
                state.draining = false;
                savePlayerProfile(uuid);
            }
        }
    }

    // --- Skrzynia nagrody na bazie BARRIER + lewitujące nagrody ---

    private void spawnRewardChest(Player player, UUID uuid, ActiveArena active) {
        active.waitingForChest = true;
        active.chestTriggered = false;
        Pos center = findSafeChestPos(active);
        active.chestPos = center;

        // Zwykła skrzynia z Minecrafta; pokrywę otwiera klient przez BlockActionPacket
        active.instance.setBlock(center, Block.CHEST);

        showTitle(player,
                Component.text("SKRZYNIA NAGRODY", ACCENT_GOLD, TextDecoration.BOLD),
                Component.text("Kliknij skrzynię na środku areny!", TEXT_PRIMARY),
                3);
    }

    private Pos findSafeChestPos(ActiveArena active) {
        Pos c = active.arenaCenter;
        int x = c.blockX(), y = c.blockY(), z = c.blockZ();
        for (int dy = -2; dy <= 2; dy++) {
            if (!active.instance.getBlock(x, y + dy - 1, z).isAir() && active.instance.getBlock(x, y + dy, z).isAir()) {
                return new Pos(x, y + dy, z);
            }
        }
        return new Pos(x, y, z);
    }

    private void triggerChestOpening(Player player, UUID uuid, ActiveArena active) {
        if (!active.waitingForChest || active.chestTriggered) return;
        active.chestTriggered = true;

        Pos chestPos = active.chestPos != null ? active.chestPos : active.arenaCenter;
        LevelConfig cfg = levels.get(active.level);
        long minCoins = cfg != null ? Math.max(0L, cfg.chestMinCoins) : 250L;
        long maxCoins = cfg != null ? Math.max(minCoins, cfg.chestMaxCoins) : 350L;
        long exactBudget = minCoins == maxCoins
                ? minCoins
                : ThreadLocalRandom.current().nextLong(minCoins, maxCoins + 1L);

        final int[] tick = {0};

        active.chestTask = MinecraftServer.getSchedulerManager().buildTask(() -> {
            try {
                if (!activeArenas.containsKey(uuid) || !player.isOnline()) return;
                tick[0]++;

                // Faza 1: skrzynia "drga" dźwiękiem i cząsteczkami
                if (tick[0] < CHEST_OPEN_TICK) {
                    if (tick[0] % 3 == 0) {
                        spawnChestParticles(active.instance, chestPos.add(0.5, 0.8, 0.5));
                        player.playSound(Sound.sound(SoundEvent.BLOCK_WOOD_HIT, Sound.Source.BLOCK, 0.7f, 0.8f + (tick[0] * 0.02f)));
                    }
                    return;
                }

                // Faza 2: otwarcie (action 1 / param 1 = skrzynia otwarta, animacja pokrywy)
                if (tick[0] == CHEST_OPEN_TICK) {
                    active.instance.sendBlockAction(chestPos, (byte) 1, (byte) 1);
                    player.playSound(Sound.sound(SoundEvent.BLOCK_CHEST_OPEN, Sound.Source.BLOCK, 1.0f, 1.0f));
                    spawnChestParticles(active.instance, chestPos.add(0.5, 1.1, 0.5));

                    int coinsBefore = active.coinDrops.size();
                    spawnExactChestCoins(active, chestPos.add(0.5, 0, 0.5), exactBudget);
                    active.chestCoinsToRelease = Math.max(0, active.coinDrops.size() - coinsBefore);
                    launchFloatingChestRewards(active, chestPos);
                    return;
                }

                // Faza 3: czekamy na zebranie monet i nagród, z limitem czasu
                boolean pickedUp = active.coinDrops.isEmpty() && active.floatingRewards.isEmpty();
                if ((tick[0] >= CHEST_FINISH_MIN_TICK && pickedUp) || tick[0] >= CHEST_MAX_WAIT_TICKS) {
                    if (active.chestTask != null) {
                        active.chestTask.cancel();
                        active.chestTask = null;
                    }
                    finishArenaAndReturnToSpawn(player, uuid, active);
                }
            } catch (Exception e) {
                System.err.println("[MobArena] Błąd zadania skrzyni (level " + active.level + "):");
                e.printStackTrace();
            }
        }).repeat(1, TimeUnit.SERVER_TICK).schedule();

        // Zabezpieczenie: arena zawsze się skończy, nawet gdy zadanie skrzyni padnie
        MinecraftServer.getSchedulerManager().buildTask(() -> {
            if (activeArenas.get(uuid) == active && !active.finishing) {
                System.err.println("[MobArena] Zabezpieczenie: wymuszam zakończenie areny gracza " + uuid);
                if (active.chestTask != null) {
                    active.chestTask.cancel();
                    active.chestTask = null;
                }
                finishArenaAndReturnToSpawn(player, uuid, active);
            }
        }).delay(Duration.ofSeconds(CHEST_FAILSAFE_SECONDS)).schedule();
    }

    private void launchFloatingChestRewards(ActiveArena active, Pos chestPos) {
        LevelConfig cfg = levels.get(active.level);
        List<RewardEntry> rewards = (cfg != null && !cfg.rewards.isEmpty())
                ? cfg.rewards
                : List.of(new RewardEntry(Material.GOLD_INGOT, Math.min(16, 2 + active.level)));

        Pos lidOrigin = chestPos.add(0.5, 1.2, 0.5);
        for (RewardEntry r : rewards) {
            Entity display = new Entity(EntityType.ITEM_DISPLAY);
            display.editEntityMeta(ItemDisplayMeta.class, meta -> {
                meta.setItemStack(ItemStack.of(r.material(), Math.max(1, r.amount())));
                meta.setScale(new Vec(0.75, 0.75, 0.75));
                meta.setTransformationInterpolationDuration(3);
                meta.setPosRotInterpolationDuration(3);
            });
            display.setInstance(active.instance, lidOrigin);
            active.floatingRewards.add(new FloatingReward(display, r, lidOrigin, Vec.ZERO));
        }
    }

    private void tickFloatingRewards(Player player, ActiveArena active) {
        if (active.floatingRewards.isEmpty()) return;

        Pos hoverCenter = (active.chestPos != null ? active.chestPos : active.arenaCenter).add(0.5, 1.6, 0.5);
        Pos pPos = player.getPosition().add(0, 1.0, 0);
        List<FloatingReward> collected = new ArrayList<>();

        synchronized (active.floatingRewards) {
            int count = active.floatingRewards.size();
            int idx = 0;
            for (FloatingReward fr : active.floatingRewards) {
                fr.ageTicks++;
                double orbit = count == 1 ? 0.0 : 0.35;
                double angle = (Math.PI * 2.0 * idx) / count + fr.ageTicks * 0.02;
                double bob = Math.sin(fr.ageTicks * 0.09 + idx) * 0.08;
                Pos target = hoverCenter.add(Math.cos(angle) * orbit, bob, Math.sin(angle) * orbit);

                fr.pos = fr.pos.add(target.sub(fr.pos).mul(0.12));
                fr.display.teleport(fr.pos.withYaw((fr.ageTicks * 4f) % 360f));

                if (fr.ageTicks > 20 && fr.pos.distance(pPos) <= REWARD_PICKUP_RANGE) {
                    player.getInventory().addItemStack(ItemStack.of(fr.reward.material(), Math.max(1, fr.reward.amount())));
                    player.playSound(Sound.sound(SoundEvent.ENTITY_PLAYER_LEVELUP, Sound.Source.PLAYER, 0.65f, 1.4f));
                    fr.display.remove();
                    collected.add(fr);
                }
                idx++;
            }
            active.floatingRewards.removeAll(collected);
        }
    }

    // Nagrody niezebrane przed końcem areny trafiają do ekwipunku, żeby nie przepadły
    private void grantLeftoverRewards(Player player, ActiveArena active) {
        synchronized (active.floatingRewards) {
            for (FloatingReward fr : active.floatingRewards) {
                player.getInventory().addItemStack(ItemStack.of(fr.reward.material(), Math.max(1, fr.reward.amount())));
                if (!fr.display.isRemoved()) fr.display.remove();
            }
            active.floatingRewards.clear();
        }
    }

    private void spawnChestParticles(InstanceContainer instance, Pos pos) {
        ParticlePacket pkt = new ParticlePacket(
                Particle.END_ROD,
                pos.x(), pos.y(), pos.z(),
                0.45f, 0.45f, 0.45f,
                0.04f,
                16
        );
        instance.sendGroupedPacket(pkt);
    }

    // --- Defaulty i zapis leveli ---

    private void initDefaultLevels() {
        LevelConfig l1 = new LevelConfig(1);
        l1.wavesCount = 2;
        l1.coinMultiplier = 1.0;
        l1.chestMinCoins = 250L;
        l1.chestMaxCoins = 350L;
        l1.rewards.add(new RewardEntry(Material.GOLD_INGOT, 4));
        l1.wave(1).mobs.put(MobPreset.HUSK.id, new MobEntry(MobPreset.HUSK, 3, 1));
        l1.wave(1).mobs.put(MobPreset.ZOMBIE.id, new MobEntry(MobPreset.ZOMBIE, 3, 1));
        l1.wave(2).mobs.put(MobPreset.HUSK.id, new MobEntry(MobPreset.HUSK, 2, 2));
        l1.wave(2).mobs.put(MobPreset.SKELETON_ARCHER.id, new MobEntry(MobPreset.SKELETON_ARCHER, 3, 2));
        levels.put(1, l1);

        LevelConfig l2 = new LevelConfig(2);
        l2.wavesCount = 3;
        l2.coinMultiplier = 1.25;
        l2.chestMinCoins = 350L;
        l2.chestMaxCoins = 500L;
        l2.rewards.add(new RewardEntry(Material.GOLD_INGOT, 6));
        l2.wave(1).mobs.put(MobPreset.SKELETON_WARRIOR.id, new MobEntry(MobPreset.SKELETON_WARRIOR, 3, 2));
        l2.wave(2).mobs.put(MobPreset.SKELETON_ARCHER.id, new MobEntry(MobPreset.SKELETON_ARCHER, 3, 2));
        l2.wave(3).mobs.put(MobPreset.PHANTOM_SPECTER.id, new MobEntry(MobPreset.PHANTOM_SPECTER, 2, 2));
        levels.put(2, l2);

        LevelConfig b3 = new LevelConfig(3);
        b3.bossLevel = true;
        b3.wavesCount = 2;
        b3.coinMultiplier = 1.5;
        b3.chestMinCoins = 500L;
        b3.chestMaxCoins = 750L;
        b3.rewards.add(new RewardEntry(Material.DIAMOND, 2));
        b3.wave(1).mobs.put(MobPreset.SKELETON_WARRIOR.id, new MobEntry(MobPreset.SKELETON_WARRIOR, 4, 3));
        b3.wave(2).mobs.put(MobPreset.WITHER_BOSS.id, new MobEntry(MobPreset.WITHER_BOSS, 1, 3));
        levels.put(3, b3);
    }

    // --- Eventy ---

    public void registerListeners(GlobalEventHandler events) {
        events.addListener(PlayerSpawnEvent.class, event -> registerPlayerHud(event.getPlayer()));

        events.addListener(PlayerBlockBreakEvent.class, event -> {
            Player player = event.getPlayer();
            if (isWand(player.getItemInMainHand())) {
                event.setCancelled(true);
                Point pt = event.getBlockPosition();
                Selection prev = selections.get(player.getUuid());
                Point pos2 = (prev != null && prev.instance() == player.getInstance()) ? prev.pos2() : null;
                selections.put(player.getUuid(), new Selection(player.getInstance(), pt, pos2));
                player.sendMessage(Component.text("• ", ACCENT_GOLD)
                        .append(Component.text("POS1: ", TEXT_PRIMARY))
                        .append(Component.text(pt.blockX() + ", " + pt.blockY() + ", " + pt.blockZ(), ACCENT_GOLD)));
                return;
            }
            if (isProtectedArenaInstance(event.getInstance())) event.setCancelled(true);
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
                        .append(Component.text("POS2: ", TEXT_PRIMARY))
                        .append(Component.text(pt.blockX() + ", " + pt.blockY() + ", " + pt.blockZ(), ACCENT_GOLD)));
                return;
            }

            ActiveArena active = activeArenas.get(player.getUuid());
            if (active != null && !active.editMode && active.waitingForChest && active.chestPos != null) {
                Point clicked = event.getBlockPosition();
                if (clicked.blockX() == active.chestPos.blockX()
                        && clicked.blockY() == active.chestPos.blockY()
                        && clicked.blockZ() == active.chestPos.blockZ()) {
                    event.setCancelled(true);
                    triggerChestOpening(player, player.getUuid(), active);
                }
            }
        });

        events.addListener(PlayerBlockPlaceEvent.class, event -> {
            if (isProtectedArenaInstance(event.getInstance())) event.setCancelled(true);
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
            Player player = event.getPlayer();
            GuiSession session = openGuis.get(player.getUuid());
            if (session == null) return;

            event.setCancelled(true);
            int slot = event.getSlot();
            if (slot < 0 || slot >= 54) return;

            switch (session.mode()) {
                case LOBBY -> handleLobbyClick(player, slot);
                case SELECT_LEVEL -> handleSelectLevelClick(player, slot);
                case INVITE_PLAYERS -> handleInviteClick(player, slot);
                case EDIT_LEVEL -> handleEditLevelGuiClick(player, session.level(), session.wave(), slot);
            }
        });

        events.addListener(InventoryClickEvent.class, event -> {});
        events.addListener(InventoryCloseEvent.class, event -> openGuis.remove(event.getPlayer().getUuid()));

        events.addListener(PlayerDisconnectEvent.class, event -> {
            Player player = event.getPlayer();
            UUID uuid = player.getUuid();
            leaveConfirmations.remove(uuid);
            pendingInvites.remove(uuid);
            openGuis.remove(uuid);
            flushCoinAnimation(uuid);
            savePlayerProfile(uuid);

            BossBar spacer = spacerCoinBars.remove(uuid);
            BossBar bar = persistentCoinBars.remove(uuid);
            BossBar eBar = energyBars.remove(uuid);
            if (eBar != null) player.hideBossBar(eBar);
            if (spacer != null) player.hideBossBar(spacer);
            if (bar != null) player.hideBossBar(bar);
            removeFromParty(uuid);
            cleanupArena(uuid, player);
        });
    }

    private boolean isProtectedArenaInstance(Instance instance) {
        return instance != null && protectedArenaInstances.contains(instance.getUuid());
    }

    // --- Komendy ---

    public void registerCommand() {
        var subArg = ArgumentType.String("sub").setSuggestionCallback((sender, ctx, suggestion) -> {
            suggestion.addEntry(new SuggestionEntry("wyjdz"));
            suggestion.addEntry(new SuggestionEntry("gui"));
            suggestion.addEntry(new SuggestionEntry("schemat"));
            suggestion.addEntry(new SuggestionEntry("level"));
        });

        var actionArg = ArgumentType.String("action").setSuggestionCallback((sender, ctx, suggestion) -> {
            String sub = ctx.getRaw("sub");
            if ("schemat".equalsIgnoreCase(sub)) {
                List.of("wand", "create", "edit", "save", "list").forEach(s -> suggestion.addEntry(new SuggestionEntry(s)));
            } else if ("level".equalsIgnoreCase(sub)) {
                List.of("gui", "boss", "waves", "set", "remove", "list").forEach(s -> suggestion.addEntry(new SuggestionEntry(s)));
            }
        });

        var nameArg = ArgumentType.String("name").setSuggestionCallback((sender, ctx, suggestion) -> {
            String sub = ctx.getRaw("sub");
            if ("level".equalsIgnoreCase(sub)) {
                for (Integer lvl : levels.keySet()) {
                    suggestion.addEntry(new SuggestionEntry(String.valueOf(lvl), Component.text("Level " + lvl)));
                }
            } else if ("schemat".equalsIgnoreCase(sub)) {
                for (String s : listSchematics()) {
                    suggestion.addEntry(new SuggestionEntry(s));
                }
            }
        });

        var mobArg = ArgumentType.String("mob").setSuggestionCallback((sender, ctx, suggestion) -> {
            String action = ctx.getRaw("action");
            if ("waves".equalsIgnoreCase(action) || "gui".equalsIgnoreCase(action)) {
                for (int w : List.of(1, 2, 3, 4, 5, 6, 8)) {
                    suggestion.addEntry(new SuggestionEntry(String.valueOf(w), Component.text("Fala " + w)));
                }
                return;
            }
            for (MobPreset p : MobPreset.values()) {
                suggestion.addEntry(new SuggestionEntry(p.id, Component.text(p.label)));
            }
        });

        var countArg = ArgumentType.Integer("count").setSuggestionCallback((sender, ctx, suggestion) -> {
            for (int c : List.of(0, 1, 2, 3, 4, 5, 8)) suggestion.addEntry(new SuggestionEntry(String.valueOf(c)));
        });

        var mobLevelArg = ArgumentType.Integer("mobLevel").setSuggestionCallback((sender, ctx, suggestion) -> {
            for (int l = 1; l <= 5; l++) suggestion.addEntry(new SuggestionEntry(String.valueOf(l), Component.text("Mob Lvl " + l)));
        });

        var waveArg = ArgumentType.Integer("wave").setSuggestionCallback((sender, ctx, suggestion) -> {
            for (int w = 1; w <= 6; w++) suggestion.addEntry(new SuggestionEntry(String.valueOf(w), Component.text("Fala " + w)));
        });

        Command cmd = new Command("mobarena", "ma");
        cmd.setDefaultExecutor((sender, ctx) -> {
            if (sender instanceof Player p) openLobbyGui(p);
        });

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player p)) return;
            if ("wyjdz".equalsIgnoreCase(ctx.get(subArg))) handleLeaveCommand(p);
            else openLobbyGui(p);
        }, subArg);

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player p)) return;
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String action = ctx.get(actionArg).toLowerCase(Locale.ROOT);
            if ("level".equals(sub) && checkAdmin(p)) {
                if ("gui".equals(action)) openEditLevelGui(p, 1, 1);
                else if ("list".equals(action)) sendLevelsList(p);
            } else if ("schemat".equals(sub) && checkAdmin(p)) {
                switch (action) {
                    case "wand" -> p.getInventory().addItemStack(ItemStack.builder(Material.BLAZE_ROD)
                            .customName(Component.text("Różdżka MobAreny", ACCENT_GOLD, TextDecoration.BOLD)).build());
                    case "save" -> saveEditedArena(p);
                    case "list" -> p.sendMessage(Component.text("Schematy: " + String.join(", ", listSchematics()), ACCENT_GOLD));
                    default -> {}
                }
            }
        }, subArg, actionArg);

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player p)) return;
            String sub = ctx.get(subArg).toLowerCase(Locale.ROOT);
            String action = ctx.get(actionArg).toLowerCase(Locale.ROOT);
            String third = ctx.get(nameArg);
            if ("schemat".equals(sub) && checkAdmin(p)) {
                if ("create".equals(action)) createSchematicFromSelection(p, third);
                else if ("edit".equals(action)) startArena(p, third, 1, true);
            } else if ("level".equals(sub) && checkAdmin(p)) {
                int lvl = parseLevel(p, third);
                if (lvl <= 0) return;
                if ("gui".equals(action)) openEditLevelGui(p, lvl, 1);
                else if ("boss".equals(action)) {
                    LevelConfig cfg = levels.computeIfAbsent(lvl, LevelConfig::new);
                    cfg.bossLevel = !cfg.bossLevel;
                    saveLevels();
                    p.sendMessage(Component.text("Level " + lvl + " -> " + (cfg.bossLevel ? "BOSS" : "ZWYKŁY"), ACCENT_GOLD));
                }
            }
        }, subArg, actionArg, nameArg);

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player p) || !checkAdmin(p)) return;
            if (!"level".equalsIgnoreCase(ctx.get(subArg))) return;
            String action = ctx.get(actionArg).toLowerCase(Locale.ROOT);
            int lvl = parseLevel(p, ctx.get(nameArg));
            if (lvl <= 0) return;
            LevelConfig cfg = levels.computeIfAbsent(lvl, LevelConfig::new);
            if ("gui".equals(action)) {
                int wave = Math.max(1, Integer.parseInt(ctx.get(mobArg)));
                openEditLevelGui(p, lvl, wave);
            } else if ("waves".equals(action)) {
                cfg.wavesCount = Math.max(1, Math.min(20, Integer.parseInt(ctx.get(mobArg))));
                for (int w = 1; w <= cfg.wavesCount; w++) cfg.wave(w);
                saveLevels();
                p.sendMessage(Component.text("Fale dla levelu " + lvl + ": " + cfg.wavesCount, ACCENT_GOLD));
            } else if ("remove".equals(action)) {
                MobPreset preset = MobPreset.fromKey(ctx.get(mobArg));
                if (preset != null) {
                    for (WaveConfig wc : cfg.waves.values()) wc.mobs.remove(preset.id);
                    saveLevels();
                    p.sendMessage(Component.text("Usunięto " + preset.label + " ze wszystkich fal levelu " + lvl, ACCENT_GOLD));
                }
            }
        }, subArg, actionArg, nameArg, mobArg);

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player p) || !checkAdmin(p)) return;
            if (!"level".equalsIgnoreCase(ctx.get(subArg)) || !"set".equalsIgnoreCase(ctx.get(actionArg))) return;
            int lvl = parseLevel(p, ctx.get(nameArg));
            MobPreset preset = MobPreset.fromKey(ctx.get(mobArg));
            if (lvl <= 0 || preset == null) return;
            int count = Math.max(0, ctx.get(countArg));
            LevelConfig cfg = levels.computeIfAbsent(lvl, LevelConfig::new);
            WaveConfig wc = cfg.wave(1);
            if (count == 0) wc.mobs.remove(preset.id);
            else wc.mobs.put(preset.id, new MobEntry(preset, count, 1));
            saveLevels();
            p.sendMessage(Component.text("Level " + lvl + " Fala 1: " + preset.label + " x" + count + " (lvl 1)", ACCENT_GOLD));
        }, subArg, actionArg, nameArg, mobArg, countArg);

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player p) || !checkAdmin(p)) return;
            if (!"level".equalsIgnoreCase(ctx.get(subArg)) || !"set".equalsIgnoreCase(ctx.get(actionArg))) return;
            int lvl = parseLevel(p, ctx.get(nameArg));
            MobPreset preset = MobPreset.fromKey(ctx.get(mobArg));
            if (lvl <= 0 || preset == null) return;
            int count = Math.max(0, ctx.get(countArg));
            int mobLvl = Math.max(1, Math.min(20, ctx.get(mobLevelArg)));
            LevelConfig cfg = levels.computeIfAbsent(lvl, LevelConfig::new);
            WaveConfig wc = cfg.wave(1);
            if (count == 0) wc.mobs.remove(preset.id);
            else wc.mobs.put(preset.id, new MobEntry(preset, count, mobLvl));
            saveLevels();
            p.sendMessage(Component.text("Level " + lvl + " Fala 1: " + preset.label + " x" + count + " [Mob Lvl " + mobLvl + "]", ACCENT_GOLD));
        }, subArg, actionArg, nameArg, mobArg, countArg, mobLevelArg);

        cmd.addSyntax((sender, ctx) -> {
            if (!(sender instanceof Player p) || !checkAdmin(p)) return;
            if (!"level".equalsIgnoreCase(ctx.get(subArg)) || !"set".equalsIgnoreCase(ctx.get(actionArg))) return;
            int lvl = parseLevel(p, ctx.get(nameArg));
            MobPreset preset = MobPreset.fromKey(ctx.get(mobArg));
            if (lvl <= 0 || preset == null) return;
            int count = Math.max(0, ctx.get(countArg));
            int mobLvl = Math.max(1, Math.min(20, ctx.get(mobLevelArg)));
            int wave = Math.max(1, Math.min(20, ctx.get(waveArg)));
            LevelConfig cfg = levels.computeIfAbsent(lvl, LevelConfig::new);
            WaveConfig wc = cfg.wave(wave);
            if (count == 0) wc.mobs.remove(preset.id);
            else wc.mobs.put(preset.id, new MobEntry(preset, count, mobLvl));
            saveLevels();
            p.sendMessage(Component.text("Level " + lvl + " Fala " + wave + ": " + preset.label + " x" + count + " [Mob Lvl " + mobLvl + "]", ACCENT_GOLD));
        }, subArg, actionArg, nameArg, mobArg, countArg, mobLevelArg, waveArg);

        Command teamJoin = new Command("teamjoin");
        teamJoin.setDefaultExecutor((sender, ctx) -> {
            if (!(sender instanceof Player player)) return;
            UUID leaderId = pendingInvites.remove(player.getUuid());
            if (leaderId == null) {
                player.sendMessage(Component.text("Brak aktywnego zaproszenia.", TEXT_PRIMARY));
                return;
            }
            Party party = partiesByPlayer.get(leaderId);
            if (party == null || party.members.size() >= MAX_TEAM_SIZE) {
                player.sendMessage(Component.text("Drużyna nie istnieje lub jest pełna.", ACCENT_GOLD));
                return;
            }
            removeFromParty(player.getUuid());
            party.members.add(player.getUuid());
            partiesByPlayer.put(player.getUuid(), party);
            player.sendNotification(new Notification(
                    Component.text("Dołączono do drużyny!", ACCENT_GREEN, TextDecoration.BOLD),
                    FrameType.TASK,
                    Material.LIME_DYE
            ));
            openLobbyGui(player);
        });

        MinecraftServer.getCommandManager().register(cmd);
        MinecraftServer.getCommandManager().register(teamJoin);
    }

    // --- Drużyna i GUI ---

    private void sendTeamInviteNotification(Player leader, Player target) {
        target.sendNotification(new Notification(
                Component.text("Zaproszenie: " + leader.getUsername(), ACCENT_GOLD, TextDecoration.BOLD),
                FrameType.GOAL,
                Material.PAPER
        ));
        showTitle(target,
                Component.text("ZAPROSZENIE", ACCENT_GOLD, TextDecoration.BOLD),
                Component.text(leader.getUsername() + " • /teamjoin", TEXT_PRIMARY),
                4);
        target.sendMessage(Component.text("Zaproszenie do drużyny od " + leader.getUsername() + " — wpisz /teamjoin", ACCENT_GOLD));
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
        Material mat = locked ? Material.BARRIER : (isBoss ? Material.WITHER_SKELETON_SKULL : Material.SKELETON_SKULL);
        String modelId = isBoss ? MODEL_LEVEL_BOSS : MODEL_LEVEL_SKULL;

        List<Component> lore = new ArrayList<>();
        lore.add(Component.text(isBoss ? "Typ: BOSS" : "Typ: Standard", ACCENT_GOLD));
        lore.add(Component.text("Fale: " + cfg.wavesCount, TEXT_PRIMARY));
        lore.add(Component.text("Mnożnik monet: x" + String.format(Locale.US, "%.2f", cfg.coinMultiplier), ACCENT_GREEN));
        lore.add(Component.text("Skrzynia: " + cfg.chestMinCoins + "-" + cfg.chestMaxCoins, ACCENT_GOLD));
        lore.add(Component.text("Nagrody: " + cfg.rewards.size(), TEXT_MUTED));
        if (locked) lore.add(Component.text("Zablokowany", ACCENT_RED));
        else if (selected) lore.add(Component.text("Wybrany poziom", ACCENT_GREEN, TextDecoration.BOLD));
        else lore.add(Component.text("Kliknij, aby wybrać", TEXT_MUTED));

        ItemStack.Builder builder = ItemStack.builder(mat)
                .customName(Component.text("Level " + lvl + (isBoss ? " [BOSS]" : ""), ACCENT_GOLD, TextDecoration.BOLD))
                .lore(lore);
        if (!locked) builder.set(DataComponents.ITEM_MODEL, modelId);
        return builder.build();
    }

    private void applyCleanGlassTheme(Inventory inv) {
        ItemStack outer = ItemStack.builder(Material.BLACK_STAINED_GLASS_PANE).customName(Component.text(" ")).build();
        ItemStack accent = ItemStack.builder(Material.GRAY_STAINED_GLASS_PANE).customName(Component.text(" ")).build();
        int size = inv.getSize();
        for (int i = 0; i < size; i++) {
            int row = i / 9, col = i % 9;
            if (row == 0 || row == (size / 9) - 1) inv.setItemStack(i, (col == 0 || col == 8) ? accent : outer);
            else if (col == 0 || col == 8) inv.setItemStack(i, accent);
        }
    }

    private ItemStack playerHead(UUID uuid, String roleLabel) {
        Player p = MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                .filter(pl -> pl.getUuid().equals(uuid)).findFirst().orElse(null);
        String name = p != null ? p.getUsername() : uuid.toString().substring(0, 8);
        return ItemStack.builder(Material.PLAYER_HEAD)
                .set(DataComponents.PROFILE, new ResolvableProfile(new ResolvableProfile.Partial(name, uuid, List.of())))
                .customName(Component.text(name, ACCENT_GOLD, TextDecoration.BOLD))
                .lore(List.of(Component.text(roleLabel, TEXT_PRIMARY)))
                .build();
    }

    private ItemStack addMemberSlotButton() {
        return ItemStack.builder(Material.PAPER)
                .set(DataComponents.ITEM_MODEL, MODEL_SEARCH_LENS)
                .customName(Component.text("Dodaj członków", ACCENT_GOLD, TextDecoration.BOLD))
                .lore(List.of(Component.text("Kliknij, aby zaprosić", TEXT_MUTED)))
                .build();
    }

    private void openLobbyGui(Player player) {
        Party party = getOrCreateParty(player.getUuid());
        boolean isLeader = party.leader.equals(player.getUuid());
        int unlocked = getUnlockedLevel(party.leader);
        int selectedLevel = party.selectedLevel != null ? party.selectedLevel : unlocked;
        LevelConfig selectedCfg = levels.computeIfAbsent(selectedLevel, LevelConfig::new);

        Inventory inv = new Inventory(InventoryType.CHEST_6_ROW, Component.text(GUI_LOBBY_TITLE));
        applyCleanGlassTheme(inv);

        for (int i = 0; i < LOBBY_LEVEL_SLOTS.length; i++) {
            int slot = LOBBY_LEVEL_SLOTS[i];
            int lvl = selectedLevel + (i - 2);
            if (lvl < 1) {
                inv.setItemStack(slot, ItemStack.builder(Material.GRAY_STAINED_GLASS_PANE).customName(Component.text(" ")).build());
                continue;
            }
            LevelConfig cfg = levels.computeIfAbsent(lvl, LevelConfig::new);
            inv.setItemStack(slot, levelSkullIcon(lvl, cfg, lvl > unlocked, slot == LOBBY_CENTER_LEVEL_SLOT));
        }

        if (isLeader) {
            inv.setItemStack(LOBBY_START_SLOT, ItemStack.builder(Material.LIME_DYE)
                    .set(DataComponents.ITEM_MODEL, MODEL_PLAY_BUTTON)
                    .customName(Component.text("Start", ACCENT_GREEN, TextDecoration.BOLD))
                    .lore(List.of(
                            Component.text("Poziom: " + selectedLevel + (selectedCfg.bossLevel ? " [BOSS]" : ""), TEXT_PRIMARY),
                            Component.text("Mnożnik monet: x" + String.format(Locale.US, "%.2f", selectedCfg.coinMultiplier), ACCENT_GOLD),
                            Component.text("Skrzynia: " + selectedCfg.chestMinCoins + "-" + selectedCfg.chestMaxCoins, ACCENT_GREEN),
                            Component.text("Mnożnik HP: x" + String.format(Locale.US, "%.2f", hpMultiplierForParty(party)), TEXT_MUTED)
                    ))
                    .build());
        } else {
            boolean isReady = party.ready.contains(player.getUuid());
            inv.setItemStack(LOBBY_START_SLOT, ItemStack.builder(isReady ? Material.LIME_CONCRETE : Material.GRAY_CONCRETE)
                    .customName(Component.text(isReady ? "Gotowy" : "Gotowość", isReady ? ACCENT_GREEN : ACCENT_GOLD, TextDecoration.BOLD))
                    .build());
        }

        inv.setItemStack(LOBBY_LEADER_SLOT, playerHead(party.leader, "Właściciel"));

        List<UUID> nonLeaders = party.members.stream().filter(id -> !id.equals(party.leader)).toList();
        for (int i = 0; i < LOBBY_MEMBER_SLOTS.length; i++) {
            int slot = LOBBY_MEMBER_SLOTS[i];
            inv.setItemStack(slot, i < nonLeaders.size() ? playerHead(nonLeaders.get(i), "Gracz " + (i + 1)) : addMemberSlotButton());
        }

        openGuis.put(player.getUuid(), new GuiSession(GuiMode.LOBBY, selectedLevel, 1));
        player.openInventory(inv);
    }

    private void handleLobbyClick(Player player, int slot) {
        Party party = getOrCreateParty(player.getUuid());
        boolean isLeader = party.leader.equals(player.getUuid());

        for (int levelSlot : LOBBY_LEVEL_SLOTS) {
            if (slot == levelSlot) { openSelectLevelGui(player, 0); return; }
        }
        if (slot == LOBBY_START_SLOT) {
            if (!isLeader) {
                if (!party.ready.add(player.getUuid())) party.ready.remove(player.getUuid());
                openLobbyGui(player);
                return;
            }
            int lvl = party.selectedLevel != null ? party.selectedLevel : getUnlockedLevel(player.getUuid());
            List<String> schematics = listSchematics();
            if (schematics.isEmpty()) {
                player.sendMessage(Component.text("Brak schematów areny!", ACCENT_RED));
                return;
            }
            player.closeInventory();
            startArena(player, schematics.get(0), lvl, false);
            return;
        }
        for (int memberSlot : LOBBY_MEMBER_SLOTS) {
            if (slot == memberSlot) {
                if (!isLeader) { player.sendMessage(Component.text("Tylko właściciel może zapraszać.", ACCENT_GOLD)); return; }
                openInviteGui(player);
                return;
            }
        }
    }

    private void openSelectLevelGui(Player player, int offset) {
        int unlocked = getUnlockedLevel(player.getUuid());
        List<Integer> allLevels = new ArrayList<>(levels.keySet());
        int maxOffset = Math.max(0, allLevels.size() - 5);
        int clamped = Math.max(0, Math.min(maxOffset, offset));
        carouselOffsets.put(player.getUuid(), clamped);

        Inventory inv = new Inventory(InventoryType.CHEST_6_ROW, Component.text(GUI_SELECT_LEVEL_TITLE));
        applyCleanGlassTheme(inv);
        inv.setItemStack(18, ItemStack.builder(Material.ARROW).customName(Component.text("← Poprzednie", ACCENT_GOLD)).build());
        inv.setItemStack(26, ItemStack.builder(Material.ARROW).customName(Component.text("Następne →", ACCENT_GOLD)).build());

        Party party = getOrCreateParty(player.getUuid());
        for (int i = 0; i < 5 && (clamped + i) < allLevels.size(); i++) {
            int lvl = allLevels.get(clamped + i);
            inv.setItemStack(20 + i, levelSkullIcon(lvl, levels.get(lvl), lvl > unlocked, Objects.equals(party.selectedLevel, lvl)));
        }
        inv.setItemStack(49, ItemStack.builder(Material.BARRIER).customName(Component.text("Powrót", TEXT_PRIMARY)).build());

        openGuis.put(player.getUuid(), new GuiSession(GuiMode.SELECT_LEVEL, clamped, 1));
        player.openInventory(inv);
    }

    private void handleSelectLevelClick(Player player, int slot) {
        int offset = carouselOffsets.getOrDefault(player.getUuid(), 0);
        if (slot == 18) { openSelectLevelGui(player, offset - 1); return; }
        if (slot == 26) { openSelectLevelGui(player, offset + 1); return; }
        if (slot == 49) { openLobbyGui(player); return; }
        if (slot >= 20 && slot <= 24) {
            List<Integer> allLevels = new ArrayList<>(levels.keySet());
            int idx = offset + (slot - 20);
            if (idx < 0 || idx >= allLevels.size()) return;
            int lvl = allLevels.get(idx);
            if (lvl > getUnlockedLevel(player.getUuid())) return;
            getOrCreateParty(player.getUuid()).selectedLevel = lvl;
            openLobbyGui(player);
        }
    }

    private void openInviteGui(Player player) {
        Inventory inv = new Inventory(InventoryType.CHEST_6_ROW, Component.text(GUI_INVITE_TITLE));
        applyCleanGlassTheme(inv);

        List<Player> online = MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                .filter(p -> !p.getUuid().equals(player.getUuid())).limit(28).toList();
        int idx = 0;
        for (int row = 1; row <= 4 && idx < online.size(); row++) {
            for (int col = 1; col <= 7 && idx < online.size(); col++) {
                Player target = online.get(idx++);
                inv.setItemStack(row * 9 + col, ItemStack.builder(Material.PLAYER_HEAD)
                        .set(DataComponents.PROFILE, new ResolvableProfile(new ResolvableProfile.Partial(target.getUsername(), target.getUuid(), List.of())))
                        .customName(Component.text("Zaproś: " + target.getUsername(), ACCENT_GOLD)).build());
            }
        }
        inv.setItemStack(49, ItemStack.builder(Material.BARRIER).customName(Component.text("Powrót", TEXT_PRIMARY)).build());
        openGuis.put(player.getUuid(), new GuiSession(GuiMode.INVITE_PLAYERS, -1, 1));
        player.openInventory(inv);
    }

    private void handleInviteClick(Player player, int slot) {
        if (slot == 49) { openLobbyGui(player); return; }
        int row = slot / 9, col = slot % 9;
        if (row < 1 || row > 4 || col < 1 || col > 7) return;
        int slotIndex = (row - 1) * 7 + (col - 1);
        List<Player> online = MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                .filter(p -> !p.getUuid().equals(player.getUuid())).limit(28).toList();
        if (slotIndex < 0 || slotIndex >= online.size()) return;
        Player target = online.get(slotIndex);
        Party party = getOrCreateParty(player.getUuid());
        if (party.members.size() >= MAX_TEAM_SIZE) {
            player.sendMessage(Component.text("Drużyna jest pełna (max 5).", ACCENT_GOLD));
            return;
        }
        pendingInvites.put(target.getUuid(), player.getUuid());
        sendTeamInviteNotification(player, target);
        player.sendMessage(Component.text("Wysłano zaproszenie do " + target.getUsername(), TEXT_PRIMARY));
    }

    private int mobEditSlot(int index) {
        return 10 + index + (index >= 7 ? 2 : 0);
    }

    private void openEditLevelGui(Player player, int level, int wave) {
        LevelConfig cfg = levels.computeIfAbsent(level, LevelConfig::new);
        int clampedWave = Math.max(1, Math.min(cfg.wavesCount, wave));
        WaveConfig wc = cfg.wave(clampedWave);

        Inventory inv = new Inventory(InventoryType.CHEST_6_ROW,
                Component.text(GUI_EDIT_LEVEL_PREFIX + level + " • Fala " + clampedWave + "/" + cfg.wavesCount));
        applyCleanGlassTheme(inv);

        MobPreset[] presets = MobPreset.values();
        for (int i = 0; i < presets.length; i++) {
            MobPreset p = presets[i];
            MobEntry entry = wc.mobs.get(p.id);
            int count = entry != null ? entry.count() : 0;
            int mobLvl = entry != null ? entry.mobLevel() : 1;
            inv.setItemStack(mobEditSlot(i), ItemStack.builder(p.icon)
                    .amount(Math.max(1, Math.min(64, count == 0 ? 1 : count)))
                    .customName(Component.text(p.label + " x" + count + " [Lvl " + mobLvl + "]", ACCENT_GOLD))
                    .lore(List.of(
                            Component.text("Fala " + clampedWave + " • HP: " + (int) scaledMobHp(p, mobLvl), TEXT_PRIMARY),
                            Component.text("Dmg: " + String.format(Locale.US, "%.1f", scaledMobDamage(p, mobLvl)), TEXT_MUTED),
                            Component.text("Klik: +1 ilość (po 8 reset + Lvl+1)", TEXT_MUTED)
                    )).build());
        }

        inv.setItemStack(18, ItemStack.builder(Material.ARROW).customName(Component.text("← Poprzednia fala", ACCENT_GOLD)).build());
        inv.setItemStack(26, ItemStack.builder(Material.ARROW).customName(Component.text("Następna fala →", ACCENT_GOLD)).build());

        inv.setItemStack(30, ItemStack.builder(cfg.bossLevel ? Material.WITHER_SKELETON_SKULL : Material.SKELETON_SKULL)
                .set(DataComponents.ITEM_MODEL, cfg.bossLevel ? MODEL_LEVEL_BOSS : MODEL_LEVEL_SKULL)
                .customName(Component.text("Typ: " + (cfg.bossLevel ? "BOSS" : "ZWYKŁY"), ACCENT_GOLD, TextDecoration.BOLD)).build());

        inv.setItemStack(31, ItemStack.builder(Material.GOLD_INGOT)
                .customName(Component.text("Mnożnik monet: x" + String.format(Locale.US, "%.2f", cfg.coinMultiplier), ACCENT_GREEN, TextDecoration.BOLD))
                .lore(List.of(Component.text("Klik: +0.25 (cykl 0.50 -> 2.50)", TEXT_MUTED))).build());

        inv.setItemStack(32, ItemStack.builder(Material.CLOCK)
                .customName(Component.text("Dodaj falę (obecnie " + cfg.wavesCount + ")", ACCENT_GOLD)).build());

        inv.setItemStack(33, ItemStack.builder(Material.CHEST)
                .customName(Component.text("Skrzynia: " + cfg.chestMinCoins + "-" + cfg.chestMaxCoins + " (" + cfg.rewards.size() + " itemów)", ACCENT_GOLD, TextDecoration.BOLD))
                .lore(List.of(
                        Component.text("Klik: dodaj nagrodę (z ręki lub preset)", TEXT_MUTED),
                        Component.text("W pliku możesz zmienić CHEST_COINS;lvl;min;max", TEXT_MUTED)
                )).build());

        inv.setItemStack(49, ItemStack.builder(Material.BARRIER).customName(Component.text("Zamknij", TEXT_PRIMARY)).build());

        openGuis.put(player.getUuid(), new GuiSession(GuiMode.EDIT_LEVEL, level, clampedWave));
        player.openInventory(inv);
    }

    private void handleEditLevelGuiClick(Player player, int level, int wave, int slot) {
        LevelConfig cfg = levels.computeIfAbsent(level, LevelConfig::new);
        if (slot == 49) { player.closeInventory(); return; }
        if (slot == 18) { openEditLevelGui(player, level, wave > 1 ? wave - 1 : cfg.wavesCount); return; }
        if (slot == 26) { openEditLevelGui(player, level, wave < cfg.wavesCount ? wave + 1 : 1); return; }
        if (slot == 30) {
            cfg.bossLevel = !cfg.bossLevel;
            saveLevels();
            openEditLevelGui(player, level, wave);
            return;
        }
        if (slot == 31) {
            cfg.coinMultiplier += 0.25;
            if (cfg.coinMultiplier > 2.50) cfg.coinMultiplier = 0.50;
            saveLevels();
            openEditLevelGui(player, level, wave);
            return;
        }
        if (slot == 32) {
            cfg.wavesCount = cfg.wavesCount >= 12 ? 1 : cfg.wavesCount + 1;
            cfg.wave(cfg.wavesCount);
            saveLevels();
            openEditLevelGui(player, level, cfg.wavesCount);
            return;
        }
        if (slot == 33) {
            ItemStack hand = player.getItemInMainHand();
            if (hand != null && !hand.isAir()) {
                cfg.rewards.add(new RewardEntry(hand.material(), Math.max(1, hand.amount())));
                player.sendMessage(Component.text("Dodano nagrodę ze skrzyni: " + hand.material().key().asString() + " x" + hand.amount(), ACCENT_GREEN));
            } else {
                Material[] pool = {Material.GOLD_INGOT, Material.EMERALD, Material.DIAMOND, Material.EXPERIENCE_BOTTLE};
                Material pick = pool[cfg.rewards.size() % pool.length];
                cfg.rewards.add(new RewardEntry(pick, 3));
                player.sendMessage(Component.text("Dodano nagrodę: " + pick.key().asString() + " x3", ACCENT_GOLD));
            }
            saveLevels();
            openEditLevelGui(player, level, wave);
            return;
        }

        MobPreset[] presets = MobPreset.values();
        for (int i = 0; i < presets.length; i++) {
            if (slot == mobEditSlot(i)) {
                MobPreset p = presets[i];
                WaveConfig wc = cfg.wave(wave);
                MobEntry cur = wc.mobs.get(p.id);
                int count = cur != null ? cur.count() : 0;
                int mobLvl = cur != null ? cur.mobLevel() : 1;
                if (count < 8) count++;
                else { count = 0; mobLvl = (mobLvl % 5) + 1; }
                if (count == 0) wc.mobs.remove(p.id);
                else wc.mobs.put(p.id, new MobEntry(p, count, mobLvl));
                saveLevels();
                openEditLevelGui(player, level, wave);
                return;
            }
        }
    }

    // --- Walka, fale, AI ---

    private double scaledMobHp(MobPreset preset, int mobLevel) {
        return preset.baseHp + (Math.max(1, mobLevel) - 1) * 10.0;
    }

    private double scaledMobDamage(MobPreset preset, int mobLevel) {
        return baseMobDamage(preset, mobLevel) * MOB_DAMAGE_MULTIPLIER;
    }

    private double baseMobDamage(MobPreset preset, int mobLevel) {
        return preset.baseDamage + (Math.max(1, mobLevel) - 1) * 1.8;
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
        syncPersistentCoinHud(player);
        int alive = active.mobs.size();
        float progress = totalWaveMobs <= 0 ? 0.0f : Math.max(0.0f, Math.min(1.0f, (float) alive / totalWaveMobs));
        String tag = active.bossLevel ? " [BOSS]" : "";
        active.bossBar.name(Component.text("MOBARENA ", ACCENT_GOLD, TextDecoration.BOLD)
                .append(Component.text("• Level " + active.level + tag + " • Fala " + active.currentWave + "/" + active.totalWaves + " • Życia " + active.lives + "/" + MAX_LIVES + " • Moby " + alive, TEXT_PRIMARY)));
        active.bossBar.progress(progress);
        active.bossBar.color(active.bossLevel ? BossBar.Color.RED : BossBar.Color.YELLOW);
        showOrderedHud(player, active);
    }

    private void handlePlayerArenaDeath(Player player, ActiveArena active) {
        if (active.respawningPlayer || active.levelCompleted) return;
        active.respawningPlayer = true;
        EnergySystem.INSTANCE.refill(player.getUuid());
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
            showTitle(player, Component.text("KONIEC GRY", ACCENT_RED, TextDecoration.BOLD), Component.text("0/3 żyć", TEXT_PRIMARY), 3);
            MinecraftServer.getSchedulerManager().buildTask(() -> {
                if (player.isOnline()) {
                    player.setGameMode(active.previousGameModes.getOrDefault(uuid, GameMode.SURVIVAL));
                    player.heal();
                    spawnWarpManager.teleportToSpawnInstant(player);
                    refreshPlayerPermissionsAfterWorldSwitch(player);
                }
                flushCoinAnimation(uuid);
                savePlayerProfile(uuid);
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
            if (active.respawnTask != null) { active.respawnTask.cancel(); active.respawnTask = null; }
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
        WaveConfig wc = cfg != null ? cfg.waves.get(waveNumber) : null;
        Collection<MobEntry> entries = (wc != null && !wc.mobs.isEmpty())
                ? wc.mobs.values()
                : List.of(new MobEntry(MobPreset.ZOMBIE, 3, 1));

        double partyMult = hpMultiplierForParty(partiesByPlayer.get(player.getUuid()));
        List<Pos> pool = active.floorSpawns.isEmpty() ? List.of(active.arenaCenter) : active.floorSpawns;
        int spawned = 0;

        for (MobEntry entry : entries) {
            int count = Math.max(1, entry.count());
            int mobLvl = Math.max(1, entry.mobLevel());
            double hp = scaledMobHp(entry.preset(), mobLvl) * partyMult;
            double dmg = scaledMobDamage(entry.preset(), mobLvl) * (active.bossLevel ? 1.25 : 1.0);

            for (int i = 0; i < count; i++) {
                Pos base = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
                EntityCreature mob = new EntityCreature(entry.preset().entityType);
                mob.getAttribute(Attribute.MAX_HEALTH).setBaseValue(hp);
                mob.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(MOB_ATTR_SPEED);
                mob.heal();
                mob.setCustomName(Component.text(entry.preset().label + " [Lv." + mobLvl + "]", ACCENT_GOLD));
                mob.setCustomNameVisible(true);

                if (entry.preset().role == MobPreset.Role.MELEE_SWORD) {
                    mob.setEquipment(EquipmentSlot.MAIN_HAND, ItemStack.of(Material.IRON_SWORD));
                } else if (entry.preset().role == MobPreset.Role.RANGED_BOW) {
                    mob.setEquipment(EquipmentSlot.MAIN_HAND, ItemStack.of(Material.BOW));
                }

                double yOffset = entry.preset().role == MobPreset.Role.FLYING_SWOOP ? 2.5 : 0.1;
                mob.setInstance(active.instance, new Pos(base.x(), base.y() + yOffset, base.z()));
                active.mobs.add(new SpawnedMob(mob, entry.preset(), mobLvl, dmg));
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
        if (active.level >= currentUnlock) unlockedLevels.put(uuid, active.level + 1);
        completedLevels.computeIfAbsent(uuid, k -> ConcurrentHashMap.newKeySet()).add(active.level);
        savePlayerProfile(uuid);

        Party party = partiesByPlayer.get(uuid);
        if (party != null && party.leader.equals(uuid)) party.selectedLevel = null;

        // Brak natywnego przelewu za level — cała pula monet wylatuje ze skrzyni po jej otwarciu
        spawnRewardChest(player, uuid, active);
    }

    private void finishArenaAndReturnToSpawn(Player player, UUID uuid, ActiveArena active) {
        if (active.finishing) return;
        active.finishing = true;
        showTitle(player, Component.text("UKOŃCZONO", ACCENT_GREEN, TextDecoration.BOLD), Component.text("Level " + active.level, TEXT_PRIMARY), 3);
        grantLeftoverRewards(player, active);
        MinecraftServer.getSchedulerManager().buildTask(() -> {
            if (player.isOnline()) {
                player.heal(); // po arenie zawsze pełne zdrowie
                player.setGameMode(active.previousGameModes.getOrDefault(uuid, GameMode.SURVIVAL));
                spawnWarpManager.teleportToSpawnInstant(player);
                refreshPlayerPermissionsAfterWorldSwitch(player);
            }
            flushCoinAnimation(uuid);
            savePlayerProfile(uuid);
            cleanupArena(uuid, player);
        }).delay(Duration.ofSeconds(1)).schedule();
    }

    private void startAiLoop() {
        MinecraftServer.getSchedulerManager().buildTask(() -> {
            tickCoinAnimations();

            long now = System.currentTimeMillis();
            for (var entry : new ArrayList<>(activeArenas.entrySet())) {
                UUID uuid = entry.getKey();
                ActiveArena active = entry.getValue();
                if (active.editMode) continue;

                Player player = MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                        .filter(p -> p.getUuid().equals(uuid)).findFirst().orElse(null);
                if (player == null || !player.isOnline() || !Objects.equals(player.getInstance(), active.instance)) continue;

                try {
                    tickCoinDrops(player, active);
                    tickFloatingRewards(player, active);
                } catch (Exception e) {
                    e.printStackTrace();
                }

                // Spadek poza arenę zawsze wraca gracza na podłogę (także po zakończeniu poziomu)
                if (player.getPosition().y() < VOID_Y_THRESHOLD) {
                    // Chwila na wczytanie chunków (po wejściu na arenę), zanim cofniemy gracza
                    active.voidTicks++;
                    if (active.voidTicks >= 20) {
                        List<Pos> pool = active.floorSpawns.isEmpty() ? List.of(active.arenaCenter) : active.floorSpawns;
                        Pos target = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
                        if (active.instance.getChunkAt(target) != null) {
                            player.setVelocity(Vec.ZERO);
                            player.teleport(target.add(0, 0.1, 0));
                            active.voidTicks = 0;
                        }
                    }
                } else {
                    active.voidTicks = 0;
                }

                if (active.levelCompleted || active.respawningPlayer || active.waitingForChest) continue;
                if (player.isDead() || player.getHealth() <= 0) {
                    handlePlayerArenaDeath(player, active);
                    continue;
                }

                LevelConfig cfg = levels.get(active.level);
                double coinMult = cfg != null ? cfg.coinMultiplier : 1.0;

                active.mobs.removeIf(m -> {
                    if (m.entity.isRemoved() || m.entity.getHealth() <= 0) {
                        spawnMobCoins(active, m.entity.getPosition(), coinMult);
                        if (m.entity.getHealth() <= 0) {
                            addPlayerXp(player, xpForKill(m.preset, m.mobLevel));
                        }
                        return true;
                    }
                    return false;
                });
                updateBossBar(player, active, Math.max(active.mobs.size(), 1));

                Pos targetPos = player.getPosition();
                for (SpawnedMob sm : new ArrayList<>(active.mobs)) {
                    EntityCreature mob = sm.entity;
                    if (mob.isRemoved()) continue;
                    Pos mobPos = mob.getPosition();
                    if (mobPos.y() < MOB_RETURN_Y) {
                        returnMobToArena(active, mob);
                        continue;
                    }
                    double dx = targetPos.x() - mobPos.x();
                    double dz = targetPos.z() - mobPos.z();
                    double dist = Math.sqrt(dx * dx + dz * dz);
                    mob.lookAt(player);

                    long resumeAfter = active.resumeChaseAfterMs.getOrDefault(mob.getUuid(), 0L);
                    if (now < resumeAfter) continue;

                    if (sm.preset.role == MobPreset.Role.RANGED_BOW) {
                        if (dist > 13.0) moveTowards(active.instance, mob, mobPos, dx, dz, dist, MOB_MOVE_SPEED_BLOCKS_PER_SEC);
                        else if (dist < 6.0) moveTowards(active.instance, mob, mobPos, -dx, -dz, dist, MOB_MOVE_SPEED_BLOCKS_PER_SEC * 0.75);
                        else mob.setVelocity(new Vec(0, !mob.isOnGround() ? -MOB_GRAVITY_PER_TICK : 0, 0));

                        long lastAtk = active.lastAttackMs.getOrDefault(mob.getUuid(), 0L);
                        if (dist <= 16.0 && now - lastAtk >= RANGED_COOLDOWN_MS) {
                            active.lastAttackMs.put(mob.getUuid(), now);
                            mob.swingMainHand();
                            float dmg = (float) sm.damage;
                            if (player.getHealth() - dmg <= 0.0f) { handlePlayerArenaDeath(player, active); break; }
                            player.damage(DamageType.ARROW, dmg);
                        }
                    } else if (sm.preset.role == MobPreset.Role.FLYING_SWOOP) {
                        double dy = (targetPos.y() + 1.2) - mobPos.y();
                        double len = Math.max(0.001, Math.sqrt(dx * dx + dy * dy + dz * dz));
                        if (dist > 2.4) mob.setVelocity(new Vec((dx / len) * 4.2, (dy / len) * 2.5, (dz / len) * 4.2));
                        else tryMeleeHit(player, active, sm, now);
                    } else {
                        if (dist > 1.7) moveTowards(active.instance, mob, mobPos, dx, dz, dist, MOB_MOVE_SPEED_BLOCKS_PER_SEC);
                        else tryMeleeHit(player, active, sm, now);
                    }
                }

                if (active.waveInProgress && !active.waveSpawning && now >= active.spawnGraceUntilMs && active.mobs.isEmpty()) {
                    active.waveInProgress = false;
                    queueCoinDelta(player, active, Math.round(active.currentWave * 45L * coinMult));
                    if (active.currentWave < active.totalWaves) scheduleWave(player, active, active.currentWave + 1);
                    else completeLevelAndReturnToSpawn(player, uuid, active);
                }
            }
        }).repeat(1, TimeUnit.SERVER_TICK).schedule();
    }

    // Mob spadł poza arenę: przenosimy go na losowy punkt na podłodze i zatrzymujemy
    private void returnMobToArena(ActiveArena active, EntityCreature mob) {
        List<Pos> pool = active.floorSpawns.isEmpty() ? List.of(active.arenaCenter) : active.floorSpawns;
        Pos target = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
        mob.setVelocity(Vec.ZERO);
        mob.teleport(target.add(0, 0.1, 0));
        active.resumeChaseAfterMs.remove(mob.getUuid());
    }

    private void moveTowards(InstanceContainer instance, EntityCreature mob, Pos mobPos, double dx, double dz, double dist, double speed) {
        if (dist <= 0.001) return;
        double nx = dx / dist, nz = dz / dist;
        double vy = !mob.isOnGround()
                ? Math.max(-15.0, mob.getVelocity().y() - MOB_GRAVITY_PER_TICK)
                : (hasStepInFront(instance, mobPos, nx, nz) ? MOB_JUMP_SPEED_BLOCKS_PER_SEC : 0.0);
        mob.setVelocity(new Vec(nx * speed, vy, nz * speed));
    }

    private void tryMeleeHit(Player player, ActiveArena active, SpawnedMob sm, long now) {
        EntityCreature mob = sm.entity;
        long lastAtk = active.lastAttackMs.getOrDefault(mob.getUuid(), 0L);
        if (now - lastAtk < MOB_ATTACK_COOLDOWN_MS) return;
        active.lastAttackMs.put(mob.getUuid(), now);
        active.resumeChaseAfterMs.put(mob.getUuid(), now + POST_HIT_CHASE_DELAY_MS);
        float dmg = (float) sm.damage;
        if (player.getHealth() - dmg <= 0.0f) { handlePlayerArenaDeath(player, active); return; }
        player.damage(DamageType.MOB_ATTACK, dmg);
        mob.swingMainHand();
    }

    private boolean hasStepInFront(InstanceContainer instance, Pos mobPos, double nx, double nz) {
        int fx = (int) Math.floor(mobPos.x() + nx * 0.8);
        int fz = (int) Math.floor(mobPos.z() + nz * 0.8);
        int fy = (int) Math.floor(mobPos.y());
        return !instance.getBlock(fx, fy, fz).isAir() && instance.getBlock(fx, fy + 1, fz).isAir();
    }

    private void clearMobs(ActiveArena active) {
        synchronized (active.mobs) {
            for (SpawnedMob sm : active.mobs) if (!sm.entity.isRemoved()) sm.entity.remove();
            active.mobs.clear();
        }
        active.lastAttackMs.clear();
        active.resumeChaseAfterMs.clear();
    }

    // --- Zapis/odczyt leveli ---

    private void saveLevels() {
        try {
            List<String> lines = new ArrayList<>();
            for (var entry : levels.entrySet()) {
                int lvl = entry.getKey();
                LevelConfig cfg = entry.getValue();
                lines.add("LEVEL;" + lvl + ";" + cfg.wavesCount + ";" + cfg.bossLevel + ";" + cfg.coinMultiplier);
                lines.add("CHEST_COINS;" + lvl + ";" + cfg.chestMinCoins + ";" + cfg.chestMaxCoins);
                for (RewardEntry r : cfg.rewards) {
                    lines.add("REWARD;" + lvl + ";" + r.material().key().asString() + ";" + r.amount());
                }
                for (var wEntry : cfg.waves.entrySet()) {
                    int waveNum = wEntry.getKey();
                    for (MobEntry me : wEntry.getValue().mobs.values()) {
                        lines.add("WAVE_MOB;" + lvl + ";" + waveNum + ";" + me.preset().id + ";" + me.count() + ";" + me.mobLevel());
                    }
                }
            }
            Path tmp = levelsFile.resolveSibling(levelsFile.getFileName() + ".tmp");
            Files.write(tmp, lines, StandardCharsets.UTF_8);
            Files.move(tmp, levelsFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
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
                    LevelConfig cfg = levels.computeIfAbsent(lvl, LevelConfig::new);
                    cfg.wavesCount = Math.max(1, Integer.parseInt(parts[2]));
                    if (parts.length >= 4) cfg.bossLevel = Boolean.parseBoolean(parts[3]);
                    if (parts.length >= 5) cfg.coinMultiplier = Double.parseDouble(parts[4]);
                } else if ("CHEST_COINS".equals(parts[0]) && parts.length >= 4) {
                    int lvl = Integer.parseInt(parts[1]);
                    LevelConfig cfg = levels.computeIfAbsent(lvl, LevelConfig::new);
                    cfg.chestMinCoins = Math.max(0L, Long.parseLong(parts[2]));
                    cfg.chestMaxCoins = Math.max(cfg.chestMinCoins, Long.parseLong(parts[3]));
                } else if ("REWARD".equals(parts[0]) && parts.length >= 4) {
                    int lvl = Integer.parseInt(parts[1]);
                    Material mat = Material.fromKey(parts[2]);
                    if (mat != null) {
                        int amt = Math.max(1, Integer.parseInt(parts[3]));
                        levels.computeIfAbsent(lvl, LevelConfig::new).rewards.add(new RewardEntry(mat, amt));
                    }
                } else if ("WAVE_MOB".equals(parts[0]) && parts.length >= 6) {
                    int lvl = Integer.parseInt(parts[1]);
                    int waveNum = Math.max(1, Integer.parseInt(parts[2]));
                    MobPreset preset = MobPreset.fromKey(parts[3]);
                    if (preset != null) {
                        int count = Math.max(1, Integer.parseInt(parts[4]));
                        int mobLvl = Math.max(1, Integer.parseInt(parts[5]));
                        levels.computeIfAbsent(lvl, LevelConfig::new).wave(waveNum).mobs.put(preset.id, new MobEntry(preset, count, mobLvl));
                    }
                } else if ("MOB".equals(parts[0]) && parts.length >= 4) {
                    int lvl = Integer.parseInt(parts[1]);
                    MobPreset preset = MobPreset.fromKey(parts[2]);
                    if (preset != null) {
                        int count = Math.max(1, Integer.parseInt(parts[3]));
                        int mobLvl = parts.length >= 5 ? Math.max(1, Integer.parseInt(parts[4])) : 1;
                        levels.computeIfAbsent(lvl, LevelConfig::new).wave(1).mobs.put(preset.id, new MobEntry(preset, count, mobLvl));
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
            player.sendMessage(Component.text("Level " + entry.getKey() + (cfg.bossLevel ? " [BOSS]" : "")
                    + " (" + cfg.wavesCount + " fal, x" + cfg.coinMultiplier + ", skrzynia " + cfg.chestMinCoins + "-" + cfg.chestMaxCoins + ")", ACCENT_GOLD));
        }
    }

    private int parseLevel(Player player, String raw) {
        try { return Integer.parseInt(raw); }
        catch (NumberFormatException e) { player.sendMessage(Component.text("Podaj liczbę >= 1.", ACCENT_GOLD)); return -1; }
    }

    private void handleLeaveCommand(Player player) {
        UUID uuid = player.getUuid();
        ActiveArena active = activeArenas.get(uuid);
        if (active == null) { player.sendMessage(Component.text("Nie jesteś na arenie.", TEXT_PRIMARY)); return; }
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
        flushCoinAnimation(uuid);
        savePlayerProfile(uuid);
        cleanupArena(uuid, player);
    }

    // --- Schematy i instancje ---

    private void startArena(Player player, String schematicName, int level, boolean editMode) {
        Path file = resolveSchematicFile(schematicName);
        if (file == null || !Files.exists(file)) {
            player.sendMessage(Component.text("Brak schematu: " + schematicName, ACCENT_GOLD));
            return;
        }
        cleanupArena(player.getUuid(), player);

        InstanceContainer arenaInstance = MinecraftServer.getInstanceManager().createInstanceContainer();
        arenaInstance.setChunkSupplier(LightingChunk::new);
        arenaInstance.setTimeRate(0);
        arenaInstance.setTime(6000);
        if (!editMode) protectedArenaInstances.add(arenaInstance.getUuid());

        int sizeX = 11, sizeZ = 14;
        List<int[]> placedBlocks = new ArrayList<>();
        try {
            int minY = 40;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                if (line.startsWith("#SIZE;")) {
                    String[] s = line.split(";");
                    if (s.length >= 4) { sizeX = Integer.parseInt(s[1]); sizeZ = Integer.parseInt(s[3]); }
                    continue;
                }
                String[] parts = line.split(";", 4);
                if (parts.length < 4) continue;
                int x = Integer.parseInt(parts[0]), y = minY + Integer.parseInt(parts[1]), z = Integer.parseInt(parts[2]);
                Block block = deserializeBlock(parts[3]);
                arenaInstance.setBlock(x, y, z, block);
                if (!block.isAir()) placedBlocks.add(new int[]{x, y, z});
            }
        } catch (Exception e) { e.printStackTrace(); return; }

        List<Pos> floorSpawns = collectFloorSpawns(arenaInstance, placedBlocks);
        LevelConfig cfg = levels.computeIfAbsent(level, LevelConfig::new);
        Party party = getOrCreateParty(player.getUuid());
        Pos spawnOnArena = !floorSpawns.isEmpty() ? floorSpawns.get(floorSpawns.size() / 2) : new Pos(sizeX / 2.0 + 0.5, 42.0, sizeZ / 2.0 + 0.5);

        ActiveArena active = new ActiveArena(arenaInstance, schematicName, editMode, spawnOnArena, floorSpawns, level, cfg.bossLevel, cfg.wavesCount, party.members);
        active.previousGameModes.put(player.getUuid(), player.getGameMode() == GameMode.SPECTATOR ? GameMode.SURVIVAL : player.getGameMode());
        activeArenas.put(player.getUuid(), active);

        player.heal(); // na każdą arenę wchodzisz z pełnym zdrowiem
        player.setInstance(arenaInstance, spawnOnArena).thenRun(() -> {
            refreshPlayerPermissionsAfterWorldSwitch(player);
            if (!editMode) { updateBossBar(player, active, 1); scheduleWave(player, active, 1); }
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
            player.sendMessage(Component.text("Zaznacz POS1 i POS2 różdżką!", ACCENT_GOLD));
            return;
        }
        String cleanName = name.trim().replaceAll("[^a-zA-Z0-9_-]", "");
        int minX = Math.min(sel.pos1().blockX(), sel.pos2().blockX()), maxX = Math.max(sel.pos1().blockX(), sel.pos2().blockX());
        int minY = Math.min(sel.pos1().blockY(), sel.pos2().blockY()), maxY = Math.max(sel.pos1().blockY(), sel.pos2().blockY());
        int minZ = Math.min(sel.pos1().blockZ(), sel.pos2().blockZ()), maxZ = Math.max(sel.pos1().blockZ(), sel.pos2().blockZ());
        List<String> lines = new ArrayList<>();
        lines.add("#SIZE;" + (maxX - minX + 1) + ";" + (maxY - minY + 1) + ";" + (maxZ - minZ + 1));
        for (int x = minX; x <= maxX; x++)
            for (int y = minY; y <= maxY; y++)
                for (int z = minZ; z <= maxZ; z++) {
                    Block b = sel.instance().getBlock(x, y, z);
                    if (!b.isAir()) lines.add((x - minX) + ";" + (y - minY) + ";" + (z - minZ) + ";" + serializeBlock(b));
                }
        try {
            Files.write(schematicsDir.resolve(cleanName + ".schemtxt"), lines, StandardCharsets.UTF_8);
            player.sendMessage(Component.text("Zapisano schemat: " + cleanName, ACCENT_GOLD));
        } catch (Exception e) { e.printStackTrace(); }
    }

    private void saveEditedArena(Player player) {
        ActiveArena active = activeArenas.get(player.getUuid());
        if (active == null || !active.editMode) return;
        Path file = schematicsDir.resolve(active.schematicName + ".schemtxt");
        List<String> lines = new ArrayList<>();
        lines.add("#SIZE;64;64;64");
        for (int x = -8; x < 64; x++)
            for (int y = 35; y < 104; y++)
                for (int z = -8; z < 64; z++) {
                    Block b = active.instance.getBlock(x, y, z);
                    if (!b.isAir()) lines.add(x + ";" + (y - 40) + ";" + z + ";" + serializeBlock(b));
                }
        try {
            Files.write(file, lines, StandardCharsets.UTF_8);
            player.sendMessage(Component.text("Zapisano schemat " + active.schematicName, ACCENT_GOLD));
        } catch (Exception e) { e.printStackTrace(); }
    }

    private Path resolveSchematicFile(String rawName) {
        if (rawName == null || rawName.isBlank() || !Files.exists(schematicsDir)) return null;
        String target = rawName.trim().endsWith(".schemtxt")
                ? rawName.trim().substring(0, rawName.trim().length() - ".schemtxt".length()) : rawName.trim();
        Path exact = schematicsDir.resolve(target + ".schemtxt");
        if (Files.exists(exact)) return exact;
        try (var stream = Files.list(schematicsDir)) {
            return stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".schemtxt"))
                    .findFirst().orElse(null);
        } catch (Exception e) { return null; }
    }

    private void cleanupArena(UUID uuid, Player player) {
        ActiveArena removed = activeArenas.remove(uuid);
        if (removed == null) return;
        if (removed.waveTask != null) removed.waveTask.cancel();
        if (removed.respawnTask != null) removed.respawnTask.cancel();
        if (removed.chestTask != null) removed.chestTask.cancel();
        if (removed.chestPos != null && removed.instance != null) {
            removed.instance.setBlock(removed.chestPos, Block.AIR);
        }

        synchronized (removed.coinDrops) {
            for (CoinDrop d : removed.coinDrops) if (!d.display.isRemoved()) d.display.remove();
            removed.coinDrops.clear();
        }
        synchronized (removed.floatingRewards) {
            for (FloatingReward fr : removed.floatingRewards) if (!fr.display.isRemoved()) fr.display.remove();
            removed.floatingRewards.clear();
        }

        if (player != null && player.isOnline()) {
            player.hideBossBar(removed.bossBar);
            showOrderedHud(player, null);
        }
        clearMobs(removed);
        if (removed.instance != null) {
            protectedArenaInstances.remove(removed.instance.getUuid());
            MinecraftServer.getInstanceManager().unregisterInstance(removed.instance);
        }
    }

    private List<String> listSchematics() {
        if (!Files.exists(schematicsDir)) return List.of();
        try (var stream = Files.list(schematicsDir)) {
            return stream.filter(Files::isRegularFile).map(p -> p.getFileName().toString())
                    .filter(n -> n.toLowerCase(Locale.ROOT).endsWith(".schemtxt"))
                    .map(n -> n.substring(0, n.length() - ".schemtxt".length()))
                    .sorted(String.CASE_INSENSITIVE_ORDER).toList();
        } catch (Exception e) { return List.of(); }
    }

    private boolean isWand(ItemStack stack) {
        if (stack == null || stack.isAir() || stack.material() != Material.BLAZE_ROD) return false;
        Component name = stack.get(DataComponents.CUSTOM_NAME);
        return name != null && name.toString().contains("Różdżka MobAreny");
    }

    private boolean checkAdmin(CommandSender sender) {
        if (permissions.hasPermission(sender, "*") || permissions.hasPermission(sender, "server.mobarena.admin")) return true;
        sender.sendMessage(Component.text("Brak uprawnień!", ACCENT_RED));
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