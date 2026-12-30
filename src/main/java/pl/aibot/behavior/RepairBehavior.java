package pl.aibot.behavior;

import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import pl.aibot.core.*;
import pl.aibot.nav.Terrain;
import pl.aibot.util.Look;

/**
 * Zużyta zbroja: odskok od przeciwnika, potem naprawa (Mending).
 * Grę XP trafia losowo w uszkodzone rzeczy założone i trzymane, więc sterujemy
 * tym, co jest w ręce: najbardziej zużyty przedmiot, najpierw broń, potem narzędzia.
 */
public class RepairBehavior implements Behavior {
    private static final double LOW = 0.35;      // poniżej: przerywamy walkę
    private static final double GOOD = 0.75;     // cała zbroja powyżej: wracamy
    private static final double SAFE = 24;       // od tej odległości wolno naprawiać
    private static final double CONTACT = 16;    // bliżej: koniec naprawy, znowu uciekamy
    private static final int CORNERED = 200;     // 10 s przy przeciwniku: nie da się uciec, walczymy
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET, EquipmentSlot.HEAD};

    private boolean active, mending;
    private int delay, swapDelay, contactTicks, approach;
    private long nextPearl, fightUntil;
    private double lastDist = Double.MAX_VALUE;
    private PlayerEntity enemy, seenEnemy;
    private Vec3d seenPos;
    private long seenAt;

    @Override public BotState state() { return BotState.NAPRAWA; }

    /** Odskakujemy albo naprawiamy: nie gonimy przeciwnika. */
    public boolean isActive() { return active; }

    /** W ręce są butelki i naprawiane rzeczy: nie porządkujemy ekwipunku. */
    public boolean isRepairing() { return mending; }

    @Override
    public void newWorld() {
        active = mending = false;
        nextPearl = fightUntil = seenAt = 0;
        seenPos = null;
        lastDist = Double.MAX_VALUE;
    }

    @Override
    public boolean canRun(BotController bot) {
        long now = bot.world.getTime();
        boolean pvp = bot.config.pvp || bot.duels.inMatch() || bot.sensors.target instanceof PlayerEntity;
        track(bot, pvp);
        double worst = worstArmor(bot);
        boolean wanted = worst < (active ? GOOD : LOW) && now >= fightUntil && hasXp(bot);
        // Moby tuż obok (poza PvP): najpierw walka
        if (wanted && !pvp && bot.sensors.threat != null
                && bot.player.squaredDistanceTo(bot.sensors.threat) < 100) wanted = false;
        if (!wanted) active = mending = false;
        return wanted;
    }

    /** Najbliższy przeciwnik i to, czy się zbliża. */
    private void track(BotController bot, boolean pvp) {
        enemy = null;
        double top = Double.MAX_VALUE;
        if (pvp) {
            for (PlayerEntity p : bot.world.getPlayers()) {
                if (p == bot.player || !p.isAlive() || p.isCreative() || p.isSpectator()
                        || !bot.player.canSee(p)
                        || (!bot.duels.inMatch() && bot.config.isTrusted(p.getName().getString()))) continue;
                double d = bot.player.distanceTo(p);
                if (d < top) { top = d; enemy = p; }
            }
        }
        long now = bot.world.getTime();
        if (enemy == null) {
            approach = 0;
            if (seenPos != null && now - seenAt < 100) { // schował się: liczymy od miejsca, gdzie był
                enemy = seenEnemy;
                lastDist = bot.player.getEntityPos().distanceTo(seenPos);
            } else lastDist = Double.MAX_VALUE;
            return;
        }
        seenEnemy = enemy;
        seenPos = enemy.getEntityPos();
        seenAt = now;
        // Liczymy tylko ruch przeciwnika w naszą stronę, nie nasze własne kroki
        Vec3d toMe = bot.player.getEntityPos().subtract(enemy.getEntityPos());
        Vec3d moved = enemy.getEntityPos().subtract(new Vec3d(enemy.lastX, enemy.lastY, enemy.lastZ));
        boolean closer = toMe.lengthSquared() > 0.01 && moved.dotProduct(toMe.normalize()) > 0.12;
        approach = closer ? Math.min(approach + 1, 20) : Math.max(approach - 2, 0);
        lastDist = top;
    }

    @Override
    public void tick(BotController bot) {
        active = true;
        bot.breaker.stop(bot);
        boolean danger = enemy != null && (mending
                ? lastDist < CONTACT || (approach >= 10 && lastDist < SAFE)
                : lastDist < SAFE);
        if (danger) escape(bot);
        else mend(bot);
    }

    private void escape(BotController bot) {
        if (mending) { // od razu broń w rękę
            mending = false;
            bot.inventory.selectWeapon(bot);
        }
        long now = bot.world.getTime();
        contactTicks = lastDist < 5 ? contactTicks + 1 : 0;
        if (contactTicks > CORNERED) {
            contactTicks = 0;
            fightUntil = now + 200;
            active = false;
            return;
        }
        if (lastDist < 12 && now >= nextPearl && pearlAway(bot)) {
            nextPearl = now + 100;
            return;
        }
        bot.navigator.fleeFrom(bot, enemy.isAlive() && bot.player.canSee(enemy) ? enemy.getEntityPos() : seenPos);
    }

    /** Perła od przeciwnika, tylko gdy tam, gdzie poleci, jest na czym stanąć. */
    private boolean pearlAway(BotController bot) {
        if (SurvivalBehavior.swordInHand(bot) || SurvivalBehavior.find(bot, Items.ENDER_PEARL) < 0 || bot.player.getHealth() <= 6) return false;
        Vec3d away = bot.player.getEntityPos().subtract(enemy.getEntityPos()).multiply(1, 0, 1).normalize();
        BlockPos land = BlockPos.ofFloored(bot.player.getEntityPos().add(away.multiply(20)));
        boolean ground = false;
        for (int dy = -6; dy <= 6 && !ground; dy++) ground = Terrain.standable(bot.world, land.up(dy));
        if (!ground || !SurvivalBehavior.hold(bot, Items.ENDER_PEARL)) return false;
        bot.player.setYaw((float) Math.toDegrees(Math.atan2(-away.x, away.z)));
        bot.player.setPitch(-12f);
        bot.duels.expectTeleport();
        bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
        return true;
    }

    private void mend(BotController bot) {
        mending = true;
        contactTicks = 0;
        if (bot.player.currentScreenHandler != bot.player.playerScreenHandler) return;
        if (swapDelay > 0) swapDelay--;
        else if (rotate(bot)) swapDelay = 10;
        if (delay > 0) delay--;

        Entity orb = nearestOrb(bot);
        if (orb != null) bot.navigator.goTo(bot, orb.getBlockPos(), 0.8, true);

        if (!bot.player.getOffHandStack().isOf(Items.EXPERIENCE_BOTTLE)) {
            int i = SurvivalBehavior.find(bot, Items.EXPERIENCE_BOTTLE);
            if (i < 0 || delay > 0) return;
            bot.interaction.clickSlot(bot.player.playerScreenHandler.syncId, i < 9 ? 36 + i : i, 40,
                    SlotActionType.SWAP, bot.player);
            delay = 3;
            return;
        }
        if (delay > 0 || orb != null) return;
        bot.player.setPitch(90f);
        bot.interaction.interactItem(bot.player, Hand.OFF_HAND);
        delay = 3;
    }

    /** Do ręki bierze najbardziej zużytą rzecz z Mending; zmienia tylko przy wyraźnej różnicy. */
    private boolean rotate(BotController bot) {
        int best = -1, bestRank = 3;
        double bestLeft = 1;
        for (int i = 0; i < 36; i++) {
            ItemStack s = bot.player.getInventory().getStack(i);
            if (!mendable(s) || isArmor(s)) continue;
            double left = left(s);
            int rank = isWeapon(s) && left < GOOD ? 0 : isTool(s) && left < 0.5 ? 1 : 2;
            if (left < 1 && (rank < bestRank || (rank == bestRank && left < bestLeft))) {
                best = i;
                bestRank = rank;
                bestLeft = left;
            }
        }
        if (best < 0) return false;
        ItemStack held = bot.player.getMainHandStack();
        if (mendable(held) && left(held) < 1 && left(held) - bestLeft < 0.1) return false;
        int slot = best;
        if (slot >= 9) {
            bot.interaction.clickSlot(bot.player.playerScreenHandler.syncId, slot, 7,
                    SlotActionType.SWAP, bot.player);
            slot = 7;
        }
        bot.player.getInventory().setSelectedSlot(slot);
        return true;
    }

    private static boolean isArmor(ItemStack s) {
        var equip = s.get(net.minecraft.component.DataComponentTypes.EQUIPPABLE);
        return equip != null && equip.slot().isArmorSlot();
    }

    private static boolean isWeapon(ItemStack s) {
        return s.isIn(ItemTags.SWORDS) || s.isIn(ItemTags.AXES) || s.isOf(Items.MACE)
                || s.contains(net.minecraft.component.DataComponentTypes.PIERCING_WEAPON);
    }

    private static boolean isTool(ItemStack s) {
        return s.isIn(ItemTags.PICKAXES) || s.isIn(ItemTags.SHOVELS);
    }

    private static boolean mendable(ItemStack s) {
        return s.isDamageable() && s.getEnchantments().getEnchantments().stream()
                .anyMatch(e -> e.matchesKey(Enchantments.MENDING));
    }

    private static double left(ItemStack s) {
        return 1.0 - (double) s.getDamage() / s.getMaxDamage();
    }

    /** Najgorszy element zbroi z Mending (1 = wszystko całe lub nie ma czego naprawiać). */
    private double worstArmor(BotController bot) {
        double worst = 1;
        for (EquipmentSlot slot : ARMOR) {
            ItemStack s = bot.player.getEquippedStack(slot);
            if (mendable(s)) worst = Math.min(worst, left(s));
        }
        return worst;
    }

    private boolean hasXp(BotController bot) {
        return bot.player.getOffHandStack().isOf(Items.EXPERIENCE_BOTTLE)
                || SurvivalBehavior.find(bot, Items.EXPERIENCE_BOTTLE) >= 0 || nearestOrb(bot) != null;
    }

    private Entity nearestOrb(BotController bot) {
        Entity found = null;
        double top = 100;
        for (Entity e : bot.world.getEntities()) {
            if (!(e instanceof ExperienceOrbEntity)) continue;
            double d = bot.player.squaredDistanceTo(e);
            if (d < top) { top = d; found = e; }
        }
        return found;
    }

    @Override
    public void stop(BotController bot) {
        if (mending && bot.player != null) bot.inventory.selectWeapon(bot);
        mending = false;
        delay = swapDelay = contactTicks = 0;
    }
}
