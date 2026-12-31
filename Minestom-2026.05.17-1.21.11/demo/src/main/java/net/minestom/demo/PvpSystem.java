package net.minestom.demo;

import net.kyori.adventure.sound.Sound;
import net.minestom.server.ServerFlag;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.LivingEntity;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.damage.DamageType;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.entity.EntityAttackEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.sound.SoundEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class PvpSystem {

    private static final long HIT_COOLDOWN_MS = 450L;
    private static final double SWEEP_RADIUS_SQ = 2.2 * 2.2;
    private final Map<UUID, Long> lastHitTime = new ConcurrentHashMap<>();

    public void register(GlobalEventHandler events) {
        events.addListener(EntityAttackEvent.class, event -> {
            if (!(event.getEntity() instanceof Player attacker)) {
                return;
            }
            Entity targetEntity = event.getTarget();
            if (!(targetEntity instanceof LivingEntity target)) {
                return;
            }
            EnergySystem.INSTANCE.markAttack(attacker.getUuid());
            if (target instanceof Player targetPlayer && targetPlayer.isDead()) {
                return;
            }

            long now = System.currentTimeMillis();
            Long prev = lastHitTime.get(attacker.getUuid());
            if (prev != null && (now - prev) < HIT_COOLDOWN_MS) {
                return;
            }
            // Atak kosztuje energię; bez energii nic nie zadaje i nic nie zużywa
            if (!EnergySystem.INSTANCE.trySpendAttack(attacker.getUuid())) {
                return;
            }
            lastHitTime.put(attacker.getUuid(), now);

            ItemStack weapon = attacker.getItemInMainHand();
            double baseDamage = calculateWeaponDamage(weapon);

            boolean isCritical = isCriticalHit(attacker);
            boolean isSweep = !isCritical && isSword(weapon) && attacker.isOnGround() && !attacker.isSprinting();

            double damageAfterCrit = isCritical ? baseDamage * 1.5 : baseDamage;
            double finalDamage = applyArmorReduction(target, damageAfterCrit);

            target.damage(DamageType.PLAYER_ATTACK, (float) finalDamage);
            applyKnockback(attacker, target, isCritical ? 0.55 : 0.45, isCritical ? 0.42 : 0.36);

            if (isCritical) {
                attacker.playSound(Sound.sound(SoundEvent.ENTITY_PLAYER_ATTACK_CRIT, Sound.Source.PLAYER, 0.9f, 1.0f));
            } else if (isSweep) {
                performSwordSweep(attacker, target);
            }
        });
    }

    private boolean isCriticalHit(Player attacker) {
        Instance instance = attacker.getInstance();
        boolean inLava = false;
        if (instance != null) {
            Pos pos = attacker.getPosition();
            inLava = instance.getBlock(pos.blockX(), pos.blockY(), pos.blockZ()).compare(net.minestom.server.instance.block.Block.LAVA);
        }
        return !attacker.isOnGround()
                && attacker.getVelocity().y() < -0.05
                && !attacker.isSprinting()
                && !inLava;
    }

    private boolean isSword(ItemStack weapon) {
        if (weapon == null || weapon.isAir()) return false;
        Material mat = weapon.material();
        return mat == Material.WOODEN_SWORD
                || mat == Material.STONE_SWORD
                || mat == Material.IRON_SWORD
                || mat == Material.GOLDEN_SWORD
                || mat == Material.DIAMOND_SWORD
                || mat == Material.NETHERITE_SWORD;
    }

    private void performSwordSweep(Player attacker, LivingEntity primaryTarget) {
        Instance instance = attacker.getInstance();
        if (instance == null) return;

        Pos center = primaryTarget.getPosition();
        boolean hitAny = false;

        for (Entity entity : instance.getEntities()) {
            if (!(entity instanceof LivingEntity living)) continue;
            if (entity == attacker || entity == primaryTarget) continue;
            if (living.isDead() || living.isRemoved()) continue;
            if (living instanceof Player p && p.isDead()) continue;

            if (living.getPosition().distanceSquared(center) <= SWEEP_RADIUS_SQ) {
                double sweepDmg = applyArmorReduction(living, 1.0);
                living.damage(DamageType.PLAYER_ATTACK, (float) sweepDmg);
                applyKnockback(attacker, living, 0.30, 0.22);
                hitAny = true;
            }
        }

        if (hitAny || primaryTarget != null) {
            attacker.playSound(Sound.sound(SoundEvent.ENTITY_PLAYER_ATTACK_SWEEP, Sound.Source.PLAYER, 0.9f, 1.0f));
        }
    }

    private double calculateWeaponDamage(ItemStack weapon) {
        if (weapon == null || weapon.isAir()) {
            return 1.5;
        }
        Material mat = weapon.material();
        if (mat == Material.WOODEN_SWORD) return 4.0;
        if (mat == Material.STONE_SWORD) return 5.0;
        if (mat == Material.IRON_SWORD) return 6.0;
        if (mat == Material.GOLDEN_SWORD) return 4.0;
        if (mat == Material.DIAMOND_SWORD) return 7.0;
        if (mat == Material.NETHERITE_SWORD) return 8.0;

        if (mat == Material.WOODEN_AXE) return 7.0;
        if (mat == Material.STONE_AXE) return 9.0;
        if (mat == Material.IRON_AXE) return 9.0;
        if (mat == Material.DIAMOND_AXE) return 9.0;
        if (mat == Material.NETHERITE_AXE) return 10.0;

        return 1.5;
    }

    private double applyArmorReduction(LivingEntity target, double damage) {
        if (!(target instanceof Player player)) {
            return damage;
        }
        int armorPoints = getArmorPoints(player.getEquipment(EquipmentSlot.HELMET))
                + getArmorPoints(player.getEquipment(EquipmentSlot.CHESTPLATE))
                + getArmorPoints(player.getEquipment(EquipmentSlot.LEGGINGS))
                + getArmorPoints(player.getEquipment(EquipmentSlot.BOOTS));

        double clampedArmor = Math.min(20.0, armorPoints);
        double multiplier = 1.0 - (clampedArmor / 25.0);
        return Math.max(0.5, damage * multiplier);
    }

    private int getArmorPoints(ItemStack piece) {
        if (piece == null || piece.isAir()) {
            return 0;
        }
        Material mat = piece.material();
        if (mat == Material.LEATHER_HELMET || mat == Material.LEATHER_BOOTS || mat == Material.GOLDEN_BOOTS) return 1;
        if (mat == Material.LEATHER_LEGGINGS || mat == Material.CHAINMAIL_HELMET || mat == Material.IRON_HELMET || mat == Material.GOLDEN_HELMET) return 2;
        if (mat == Material.LEATHER_CHESTPLATE || mat == Material.IRON_BOOTS || mat == Material.DIAMOND_HELMET || mat == Material.NETHERITE_HELMET || mat == Material.DIAMOND_BOOTS || mat == Material.NETHERITE_BOOTS) return 3;
        if (mat == Material.IRON_LEGGINGS || mat == Material.GOLDEN_CHESTPLATE) return 5;
        if (mat == Material.IRON_CHESTPLATE || mat == Material.DIAMOND_LEGGINGS || mat == Material.NETHERITE_LEGGINGS) return 6;
        if (mat == Material.DIAMOND_CHESTPLATE || mat == Material.NETHERITE_CHESTPLATE) return 8;
        return 0;
    }

    private void applyKnockback(Player attacker, LivingEntity target, double horizontalStrength, double verticalStrength) {
        Pos aPos = attacker.getPosition();
        Pos tPos = target.getPosition();
        double dx = tPos.x() - aPos.x();
        double dz = tPos.z() - aPos.z();
        double length = Math.hypot(dx, dz);

        if (length < 1.0e-4) {
            dx = 0.0;
            dz = 1.0;
            length = 1.0;
        }

        double nx = (dx / length) * horizontalStrength;
        double nz = (dz / length) * horizontalStrength;

        double tpsScale = ServerFlag.SERVER_TICKS_PER_SECOND;
        Vec currentVel = target.getVelocity();
        target.setVelocity(new Vec(
                currentVel.x() * 0.5 + nx * tpsScale,
                Math.max(currentVel.y(), verticalStrength * tpsScale),
                currentVel.z() * 0.5 + nz * tpsScale
        ));
    }
}