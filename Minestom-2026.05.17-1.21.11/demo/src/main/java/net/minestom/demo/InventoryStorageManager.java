package net.minestom.demo;

import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.inventory.PlayerInventory;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class InventoryStorageManager {

    private final Path dataDir;
    // Gracze, których ekwipunek został już wczytany w tej sesji
    private final Set<UUID> loadedThisSession = ConcurrentHashMap.newKeySet();

    public InventoryStorageManager(Path dataDir) {
        this.dataDir = dataDir;
    }

    public void register(GlobalEventHandler events) {
        events.addListener(PlayerSpawnEvent.class, event -> {
            Player player = event.getPlayer();
            // PlayerSpawnEvent odpala się też przy zmianie instancji (arena <-> spawn).
            // Ekwipunek wczytujemy tylko przy pierwszym wejściu w sesji, inaczej nadpisywałby itemy z areny.
            if (!loadedThisSession.add(player.getUuid())) return;
            MinecraftServer.getSchedulerManager().buildTask(() -> loadInventory(player))
                    .delay(Duration.ofMillis(100))
                    .schedule();
        });

        events.addListener(PlayerDisconnectEvent.class, event -> {
            saveInventory(event.getPlayer());
            loadedThisSession.remove(event.getPlayer().getUuid());
        });
    }

    public void saveAllOnlinePlayers() {
        for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            saveInventory(player);
        }
    }

    public void saveInventory(Player player) {
        try {
            Files.createDirectories(dataDir);
            Path file = playerFile(player.getUuid());
            PlayerInventory inv = player.getInventory();

            List<String> lines = new ArrayList<>();
            int maxSlots = Math.max(inv.getSize(), 46);
            for (int i = 0; i < maxSlots; i++) {
                ItemStack stack = inv.getItemStack(i);
                if (stack != null && !stack.isAir()) {
                    lines.add(i + ";" + stack.material().key().asString() + ";" + stack.amount());
                }
            }

            Files.write(file, lines, StandardCharsets.UTF_8);
            System.out.println("[InvSave] Zapisano " + lines.size() + " slotow dla " + player.getUsername());
        } catch (Exception e) {
            System.err.println("[InvSave] Nie udalo sie zapisac ekwipunku gracza " + player.getUsername());
            e.printStackTrace();
        }
    }

    public void loadInventory(Player player) {
        Path file = playerFile(player.getUuid());
        if (!Files.exists(file)) {
            return;
        }

        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            PlayerInventory inv = player.getInventory();
            inv.clear();

            int loaded = 0;
            for (String line : lines) {
                String[] parts = line.split(";");
                if (parts.length < 3) {
                    continue;
                }
                int slot = Integer.parseInt(parts[0]);
                Material material = Material.fromKey(parts[1]);
                if (material == null) {
                    continue;
                }
                int amount = Integer.parseInt(parts[2]);
                if (slot >= 0 && amount > 0) {
                    inv.setItemStack(slot, ItemStack.of(material, amount));
                    loaded++;
                }
            }
            System.out.println("[InvLoad] Wczytano " + loaded + " itemow dla " + player.getUsername());
        } catch (Exception e) {
            System.err.println("[InvLoad] Nie udalo sie wczytac ekwipunku gracza " + player.getUsername());
            e.printStackTrace();
        }
    }

    private Path playerFile(UUID uuid) {
        return dataDir.resolve(uuid + ".txt");
    }
}