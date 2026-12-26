package net.minestom.demo;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.timer.TaskSchedule;

import java.util.concurrent.atomic.AtomicBoolean;

public final class WorldSaveManager {

    private final InstanceContainer instance;
    private final InventoryStorageManager inventoryStorage;
    private final AtomicBoolean saving = new AtomicBoolean(false);

    public WorldSaveManager(InstanceContainer instance, InventoryStorageManager inventoryStorage) {
        this.instance = instance;
        this.inventoryStorage = inventoryStorage;
    }

    public void startAutoSave() {
        MinecraftServer.getSchedulerManager().buildTask(this::saveAll)
                .repeat(TaskSchedule.minutes(10))
                .delay(TaskSchedule.minutes(10))
                .schedule();
    }

    public void saveAll() {
        if (!saving.compareAndSet(false, true)) {
            return;
        }
        try {
            instance.saveChunksToStorage().join();
            inventoryStorage.saveAllOnlinePlayers();
            System.out.println("[Save] Zapisano serwer, swiat oraz ekwipunki graczy.");
        } catch (Exception e) {
            System.err.println("[Save] Blad podczas zapisu serwera/swiata/graczy");
            e.printStackTrace();
        } finally {
            saving.set(false);
        }
    }

    public void registerCommands() {
        var commandManager = MinecraftServer.getCommandManager();

        Command saveServerCmd = new Command("saveserver");
        saveServerCmd.setDefaultExecutor((sender, context) -> {
            sender.sendMessage(Component.text("Rozpoczynam zapis serwera, świata i ekwipunków...", NamedTextColor.YELLOW));
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                saveAll();
                sender.sendMessage(Component.text("Zapis zakończony.", NamedTextColor.GREEN));
            });
        });

        Command stopCmd = new Command("stop");
        stopCmd.setDefaultExecutor((sender, context) -> {
            sender.sendMessage(Component.text("Zapisywanie serwera, świata i danych oraz zamykanie...", NamedTextColor.RED));
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                saveAll();
                MinecraftServer.stopCleanly();
            });
        });

        commandManager.register(saveServerCmd);
        commandManager.register(stopCmd);
    }
}