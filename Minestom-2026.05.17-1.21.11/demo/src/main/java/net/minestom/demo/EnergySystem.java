package net.minestom.demo;

import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.utils.time.TimeUnit;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Energia gracza: 100/100 na start.
 * - Każdy atak mieczem kosztuje ATTACK_COST (3).
 * - Bez energii (mniej niż koszt) atak nic nie zadaje i nic nie zużywa.
 * - Regeneracja: chodzenie 1% maks./s, stanie 2.5% maks. co 0.25 s.
 * - Po ataku regeneracja jest wstrzymana na ATTACK_PAUSE_MS.
 */
public final class EnergySystem {

    public static final EnergySystem INSTANCE = new EnergySystem();

    public static final double MAX = 100.0;
    public static final double ATTACK_COST = 3.0;

    private static final double WALK_REGEN_PER_SEC = MAX * 0.01;      // 1% maks. na sekundę
    private static final double STAND_REGEN_PER_STEP = MAX * 0.025;   // 2.5% maks. co krok
    private static final int STAND_STEP_TICKS = 5;                    // 0.25 s = 5 ticków
    private static final long ATTACK_PAUSE_MS = 1000L;                // interpretacja: 1 s przerwy po ataku
    private static final double MOVE_THRESHOLD = 0.02;                // ruch poziomy w jednym ticku

    private final Map<UUID, Double> energy = new ConcurrentHashMap<>();
    private final Map<UUID, Pos> lastPos = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> standTicks = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAttackMs = new ConcurrentHashMap<>();

    private EnergySystem() {}

    public double get(UUID id) {
        return energy.getOrDefault(id, MAX);
    }

    /** Zużywa energię na atak. Zwraca false, gdy energii jest za mało (wtedy nic nie zużywa). */
    public boolean trySpendAttack(UUID id) {
        double cur = get(id);
        if (cur < ATTACK_COST) return false;
        energy.put(id, cur - ATTACK_COST);
        return true;
    }

    /** Odnawia energię do pełna (np. po śmierci). */
    public void refill(UUID id) {
        energy.put(id, MAX);
    }

    /** Każdy zamach mieczem wstrzymuje regenerację na chwilę (także bez energii). */
    public void markAttack(UUID id) {
        lastAttackMs.put(id, System.currentTimeMillis());
    }

    public void start() {
        MinecraftServer.getSchedulerManager().buildTask(this::tick)
                .repeat(1, TimeUnit.SERVER_TICK)
                .schedule();
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            UUID id = p.getUuid();
            Pos current = p.getPosition();
            Pos prev = lastPos.put(id, current);

            long lastAtk = lastAttackMs.getOrDefault(id, 0L);
            if (now - lastAtk < ATTACK_PAUSE_MS) {
                standTicks.put(id, 0);
                continue;
            }

            boolean moving = prev != null
                    && (Math.abs(current.x() - prev.x()) + Math.abs(current.z() - prev.z())) > MOVE_THRESHOLD;

            double cur = get(id);
            if (moving) {
                standTicks.put(id, 0);
                cur += WALK_REGEN_PER_SEC / 20.0;
            } else {
                int t = standTicks.getOrDefault(id, 0) + 1;
                if (t >= STAND_STEP_TICKS) {
                    t = 0;
                    cur += STAND_REGEN_PER_STEP;
                }
                standTicks.put(id, t);
            }
            energy.put(id, Math.min(MAX, cur));
        }
    }
}
