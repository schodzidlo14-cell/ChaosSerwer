package net.minestom.demo;

import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.minestom.demo.block.SignHandler;
import net.minestom.demo.block.TestBlockHandler;
import net.minestom.demo.block.placement.BedPlacementRule;
import net.minestom.demo.block.placement.DripstonePlacementRule;
import net.minestom.demo.commands.*;
import net.minestom.demo.recipe.ShapelessRecipe;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandManager;
import net.minestom.server.component.DataComponents;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.server.ServerListPingEvent;
import net.minestom.server.extras.lan.OpenToLAN;
import net.minestom.server.extras.lan.OpenToLANConfig;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockEntityType;
import net.minestom.server.instance.block.BlockManager;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.ping.Status;
import net.minestom.server.recipe.RecipeBookCategory;
import net.minestom.server.registry.RegistryKey;
import net.minestom.server.registry.RegistryTag;
import net.minestom.server.registry.TagKey;
import net.minestom.server.utils.time.TimeUnit;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public class Main {

    private static final String RESOURCE_PACK_URL =
            "https://github.com/schodzidlo14-cell/chaostxt/releases/download/v4/Txt_Chaos_v4.zip";
    private static final String RESOURCE_PACK_SHA1 =
            "c70af9095a5202de5287a1eeade85ae8906cbc53";

    public static void main(String[] args) {
        System.setProperty("minestom.new-socket-write-lock", "true");
        MinecraftServer.setCompressionThreshold(0);

        MinecraftServer minecraftServer = MinecraftServer.init(new Auth.Offline());

        BlockManager blockManager = MinecraftServer.getBlockManager();
        blockManager.registerBlockPlacementRule(new DripstonePlacementRule());
        var beds = Block.values().stream()
                .filter(block -> BlockEntityType.BED.equals(block.registry().blockEntityType()))
                .toList();
        beds.forEach(block -> blockManager.registerBlockPlacementRule(new BedPlacementRule(block)));
        blockManager.registerHandler(TestBlockHandler.INSTANCE.getKey(), () -> TestBlockHandler.INSTANCE);

        CommandManager commandManager = MinecraftServer.getCommandManager();
        commandManager.register(new TestCommand());
        commandManager.register(new EntitySelectorCommand());
        commandManager.register(new HealthCommand());
        commandManager.register(new LegacyCommand());
        commandManager.register(new DimensionCommand());
        commandManager.register(new TeleportCommand());
        commandManager.register(new PlayersCommand());
        commandManager.register(new FindCommand());
        commandManager.register(new TitleCommand());
        commandManager.register(new BookCommand());
        commandManager.register(new ShootCommand());
        commandManager.register(new HorseCommand());
        commandManager.register(new EchoCommand());
        commandManager.register(new SummonCommand());
        commandManager.register(new RemoveCommand());
        commandManager.register(new GiveCommand());
        commandManager.register(new SetBlockCommand());
        commandManager.register(new AutoViewCommand());
        commandManager.register(new GamemodeCommand());
        commandManager.register(new ExecuteCommand());
        commandManager.register(new RedirectTestCommand());
        commandManager.register(new DebugGridCommand());
        commandManager.register(new DisplayCommand());
        commandManager.register(new NotificationCommand());
        commandManager.register(new TestCommand2());
        commandManager.register(new ConfigCommand());
        commandManager.register(new SidebarCommand());
        commandManager.register(new SetEntityType());
        commandManager.register(new RelightCommand());
        commandManager.register(new KillCommand());
        commandManager.register(new WeatherCommand());
        commandManager.register(new PotionCommand());
        commandManager.register(new CookieCommand());
        commandManager.register(new WorldBorderCommand());
        commandManager.register(new TransferCommand());
        commandManager.register(new TestInstabreakCommand());
        commandManager.register(new AttributeCommand());
        commandManager.register(new PrimedTNTCommand());
        commandManager.register(new SleepCommand());
        commandManager.register(new MinecartCommand());
        commandManager.register(new BelowNameCommand());

        commandManager.setUnknownCommandCallback((sender, command) ->
                sender.sendMessage(Component.text("Unknown command", NamedTextColor.RED)));

        MinecraftServer.getBenchmarkManager().enable(Duration.of(10, TimeUnit.SECOND));
        MinecraftServer.getSchedulerManager().buildShutdownTask(() -> System.out.println("Good night"));

        RegistryTag<Block> tag = Block.staticRegistry().getTag(TagKey.ofHash("#minecraft:all_signs"));
        SignHandler signHandler = new SignHandler();
        for (RegistryKey<Block> key : Objects.requireNonNull(tag)) {
            blockManager.registerHandler(key.key(), () -> signHandler);
        }

        byte[] favicon;
        try (InputStream stream = Main.class.getResourceAsStream("/minestom.png")) {
            favicon = Objects.requireNonNull(stream).readAllBytes();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        GlobalEventHandler globalEventHandler = MinecraftServer.getGlobalEventHandler();

        globalEventHandler.addListener(ServerListPingEvent.class, event -> {
            Status.PlayerInfo.Builder builder = Status.PlayerInfo.builder(Status.PlayerInfo.online(20))
                    .sample("The first line is separated from the others")
                    .sample("Could be a name, or a message");

            if (event.getConnection() != null) {
                String ip = event.getConnection().getServerAddress();
                builder = builder
                        .sample("IP test: " + event.getConnection().getRemoteAddress())
                        .sample("Connection Info:")
                        .sample(Component.text('-', NamedTextColor.DARK_GRAY)
                                .append(Component.text(" IP: ", NamedTextColor.GRAY))
                                .append(Component.text(ip != null ? ip : "???", NamedTextColor.YELLOW)))
                        .sample(Component.text('-', NamedTextColor.DARK_GRAY)
                                .append(Component.text(" PORT: ", NamedTextColor.GRAY))
                                .append(Component.text(event.getConnection().getServerPort())))
                        .sample(Component.text('-', NamedTextColor.DARK_GRAY)
                                .append(Component.text(" VERSION: ", NamedTextColor.GRAY))
                                .append(Component.text(event.getConnection().getProtocolVersion())));
            }

            builder = builder
                    .sample(Component.text("Time", NamedTextColor.YELLOW)
                            .append(Component.text(": ", NamedTextColor.GRAY))
                            .append(Component.text(System.currentTimeMillis(), Style.style(TextDecoration.ITALIC))))
                    .sample(Component.text("You can use ")
                            .append(Component.text("styling too!", NamedTextColor.RED, TextDecoration.BOLD)));

            event.setStatus(Status.builder()
                    .description(Component.text("This is a Minestom Server", TextColor.color(0x66b3ff)))
                    .favicon(favicon)
                    .playerInfo(builder.build())
                    .build());
        });

        ResourcePackInfo mobArenaPack = ResourcePackInfo.resourcePackInfo(
                UUID.nameUUIDFromBytes("mobarena-pack".getBytes(StandardCharsets.UTF_8)),
                URI.create(RESOURCE_PACK_URL),
                RESOURCE_PACK_SHA1
        );

        globalEventHandler.addListener(PlayerSpawnEvent.class, event -> {
            if (event.isFirstSpawn()) {
                event.getPlayer().sendResourcePacks(
                        ResourcePackRequest.resourcePackRequest()
                                .packs(mobArenaPack)
                                .required(false)
                                .build()
                );
            }
        });

        MinecraftServer.getRecipeManager().addRecipe(new ShapelessRecipe(
                RecipeBookCategory.CRAFTING_MISC,
                List.of(Material.DIRT),
                ItemStack.builder(Material.GOLD_BLOCK)
                        .set(DataComponents.CUSTOM_NAME, Component.text("abc"))
                        .build()
        ));

        PlayerInit playerInit = new PlayerInit();
        playerInit.init();

        InventoryStorageManager inventoryStorage = new InventoryStorageManager(Path.of("playerdata"));
        inventoryStorage.register(globalEventHandler);

        PvpSystem pvpSystem = new PvpSystem();
        pvpSystem.register(globalEventHandler);
        EnergySystem.INSTANCE.start();

        Instance firstInstance = playerInit.getMainInstance();
        if (firstInstance == null) {
            firstInstance = MinecraftServer.getInstanceManager().getInstances().stream().findFirst().orElse(null);
        }

        PermissionManager permissionManager = new PermissionManager(Path.of("permissions.txt"));
        permissionManager.registerListeners(globalEventHandler);
        permissionManager.registerCommand();

        if (firstInstance instanceof InstanceContainer mainContainer) {
            WorldSaveManager worldSaveManager = new WorldSaveManager(mainContainer, inventoryStorage);
            worldSaveManager.startAutoSave();
            worldSaveManager.registerCommands();

            SpawnWarpManager spawnWarpManager = new SpawnWarpManager(
                    mainContainer,
                    permissionManager,
                    Path.of("spawn.txt"),
                    Path.of("warps.txt")
            );
            spawnWarpManager.registerEvents(globalEventHandler);
            spawnWarpManager.registerCommands();

            NpcHologramManager npcHologramManager = new NpcHologramManager(
                    mainContainer,
                    permissionManager,
                    Path.of("npcs.txt"),
                    Path.of("holograms.txt")
            );
            npcHologramManager.registerEvents(globalEventHandler);
            npcHologramManager.registerCommands();
            npcHologramManager.loadAndSpawnAll();

            MobArenaManager mobArenaManager = new MobArenaManager(
                    Path.of("mobarena_schematics"),
                    permissionManager,
                    spawnWarpManager
            );
            mobArenaManager.registerListeners(globalEventHandler);
            mobArenaManager.registerCommand();
        }

        OpenToLAN.open(new OpenToLANConfig().eventCallDelay(Duration.of(1, TimeUnit.DAY)));

        int port = resolveServerPort(args);
        minecraftServer.start("0.0.0.0", port);
        System.out.println("Done (1.000s)! For help, type \"help\"");
    }

    private static int resolveServerPort(String[] args) {
        for (String arg : args) {
            if (arg.startsWith("--port=")) {
                try {
                    return Integer.parseInt(arg.substring("--port=".length()).trim());
                } catch (NumberFormatException ignored) {
                }
            }
        }
        for (String envKey : new String[]{"SERVER_PORT", "PORT", "MINESTOM_PORT"}) {
            String val = System.getenv(envKey);
            if (val != null && !val.isBlank()) {
                try {
                    return Integer.parseInt(val.trim());
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return 25565;
    }
}