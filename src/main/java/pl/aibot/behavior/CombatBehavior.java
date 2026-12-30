package pl.aibot.behavior;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.CreeperEntity;
import net.minecraft.util.Hand;
import net.minecraft.block.Blocks;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.math.Direction;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.RaycastContext;
import net.minecraft.util.math.Vec3d;
import pl.aibot.core.*;
import pl.aibot.nav.Terrain;
import pl.aibot.util.AimHumanizer;
import pl.aibot.util.Gaze;
import pl.aibot.util.Look;
import pl.aibot.util.Sensors;

/** Podchodzenie, krążenie i ciosy z zachowaniem cooldownu. */
public class CombatBehavior implements Behavior {
    private static final double ATTACK_REACH = 2.95;
    private static final double JAB_MIN = 2.1, JAB_REACH = 4.3; // zasięg pchnięcia włócznią
    private boolean jumping, charging;       // skok z wind charge, szarża włócznią
    private int chargeTicks;
    private long smashUntil, nextSmash, nextCharge;
    private int ticks;
    private static final int REACTION = 5;          // czas reakcji w tickach (0,25 s)
    private static final long MEMORY = 200;         // 10 s szukania po zgubieniu celu
    private LivingEntity last;
    private BlockPos lastSeen;
    private long seenAt;
    private int visibleTicks;
    private final Chase chase = new Chase();
    private BlockPos water, trap;   // wylana woda do zebrania; nasza pajęczyna
    private long scoopAt, nextTrap, nextAttack;
    private final AimHumanizer aim = new AimHumanizer();
    private final java.util.Random random = new java.util.Random();

    private static final int STAP_TICKS = 3;         // ile ticków trzymamy S po ciosie
    private static final double CRIT_CHANCE = 0.35;  // reszta to ciosy w sprincie
    private int stapTicks, strafeTicks, strafeSide = 1, returnSlot = -1;
    private boolean critNext, followUp;
    private Brain.Tactic tactic = Brain.Tactic.NEUTRAL;
    private int readyTicks;          // od ilu ticków naładowany cios czeka na trafienie
    private long nextLava;

    @Override public BotState state() { return BotState.WALKA; }

    // Czas świata na nowej arenie bywa mniejszy, więc stare "nie bij przed X" blokowałoby ciosy
    @Override
    public void newWorld() {
        nextAttack = nextTrap = nextLava = scoopAt = seenAt = 0;
        last = null;
        water = trap = null;
        followUp = false;
        jumping = charging = false;
        smashUntil = nextSmash = nextCharge = 0;
        aim.reset();
        readyTicks = visibleTicks = 0;
    }

    @Override
    public boolean canRun(BotController bot) {
        if (bot.sensors.target != null) return true;
        visibleTicks = 0;
        return last != null && last.isAlive() && !last.isRemoved() && last.getEntityWorld() == bot.world
                && bot.world.getTime() - seenAt < MEMORY;
    }

    /** Cel zniknął za blokami: idziemy tam, gdzie był widziany, i rozkopujemy zasłonę. */
    private void search(BotController bot) {
        Vec3d point = Vec3d.ofBottomCenter(lastSeen).add(0, 1, 0);
        BlockHitResult hit = bot.world.raycast(new RaycastContext(bot.player.getEyePos(), point,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, bot.player));
        if (!bot.config.focus && hit.getType() == HitResult.Type.BLOCK && bot.breaker.inReach(bot, hit.getBlockPos())
                && bot.breaker.tick(bot, hit.getBlockPos())) return;
        bot.breaker.stop(bot);
        if (chase.go(bot, lastSeen)) last = null; // nikogo tu nie ma
    }

    /** Gdy przeciwnik stoi w pajęczynie, celujemy wyżej, ponad nią. */
    private Vec3d aimPoint(BotController bot, LivingEntity t) {
        return bot.world.getBlockState(t.getBlockPos()).isOf(Blocks.COBWEB)
                ? t.getEyePos() : t.getBoundingBox().getCenter();
    }

    private BlockHitResult ray(BotController bot, Vec3d to, RaycastContext.FluidHandling fluids) {
        return bot.world.raycast(new RaycastContext(bot.player.getEyePos(), to,
                RaycastContext.ShapeType.OUTLINE, fluids, bot.player));
    }

    private void pour(BotController bot, BlockHitResult web) {
        if (!SurvivalBehavior.hold(bot, Items.WATER_BUCKET)) return;
        Look.at(bot.player, Vec3d.ofCenter(web.getBlockPos()), 180f);
        bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
        water = web.getBlockPos().offset(web.getSide()).toImmutable();
        scoopAt = bot.world.getTime() + 12;
    }

    private void scoop(BotController bot) {
        if (bot.breaker.inReach(bot, water) && SurvivalBehavior.hold(bot, Items.BUCKET)) {
            Look.at(bot.player, Vec3d.ofCenter(water), 180f);
            bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
        }
        water = null;
    }

    /** Stawia pajęczynę pod nogami przeciwnika, żeby go spowolnić (najwyżej co 5 s). */
    private boolean placeTrap(BotController bot, LivingEntity t) {
        if (bot.world.getTime() < nextTrap || visibleTicks <= REACTION || !t.isOnGround()) return false;
        BlockPos feet = t.getBlockPos();
        BlockPos floor = feet.down();
        Vec3d top = Vec3d.ofBottomCenter(feet);
        if (bot.player.getEyePos().distanceTo(top) > 4.3 || feet.equals(bot.player.getBlockPos())
                || !bot.world.getBlockState(feet).isReplaceable()
                || !bot.world.getBlockState(floor).isSideSolidFullSquare(bot.world, floor, Direction.UP)) return false;
        BlockHitResult seen = ray(bot, top.add(0, -0.05, 0), RaycastContext.FluidHandling.NONE);
        if (seen.getType() == HitResult.Type.BLOCK && !seen.getBlockPos().equals(floor)) return false;
        if (!SurvivalBehavior.hold(bot, Items.COBWEB)) return false;
        Look.at(bot.player, top, 180f);
        bot.interaction.interactBlock(bot.player, Hand.MAIN_HAND,
                new BlockHitResult(top, Direction.UP, floor, false));
        bot.player.swingHand(Hand.MAIN_HAND);
        trap = feet.toImmutable();
        nextTrap = bot.world.getTime() + (long) bot.learning.current[2];
        return true;
    }

    /** Lawa pod nogi przeciwnika; po chwili zbieramy ją do wiadra (najwyżej co 10 s). */
    private boolean pourLava(BotController bot, LivingEntity t) {
        if (!(t instanceof net.minecraft.entity.player.PlayerEntity) || water != null
                || bot.world.getTime() < nextLava || visibleTicks <= REACTION
                || !t.isOnGround() || t.isOnFire()) return false;
        BlockPos feet = t.getBlockPos();
        BlockPos floor = feet.down();
        Vec3d top = Vec3d.ofBottomCenter(feet);
        double flat = Math.hypot(top.x - bot.player.getX(), top.z - bot.player.getZ());
        if (flat < 2.5 || bot.player.getEyePos().distanceTo(top) > 4.3
                || !bot.world.getBlockState(feet).isReplaceable()
                || !bot.world.getBlockState(floor).isSideSolidFullSquare(bot.world, floor, Direction.UP)
                || !SurvivalBehavior.hold(bot, Items.LAVA_BUCKET)) return false;
        Look.at(bot.player, top, 180f);
        bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
        water = feet.toImmutable(); // scoop() zbiera ciecz z tego miejsca
        scoopAt = bot.world.getTime() + 12;
        nextLava = bot.world.getTime() + 200;
        return true;
    }

    /** Czy celownik naprawdę leży na przeciwniku i nie zasłania go żaden blok. */
    private boolean aimingAt(BotController bot, LivingEntity t, double reach) {
        Vec3d eye = bot.player.getEyePos();
        Vec3d end = eye.add(bot.player.getRotationVec(1f).multiply(reach + 0.05));
        var point = t.getBoundingBox().raycast(eye, end);
        return point.isPresent() && bot.world.raycast(new RaycastContext(eye, point.get(),
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, bot.player))
                .getType() == HitResult.Type.MISS;
    }

    private void raiseShield(BotController bot) {
        var off = bot.player.getOffHandStack();
        if (!off.isOf(Items.SHIELD) || bot.player.getItemCooldownManager().isCoolingDown(off)) return;
        if (!bot.player.isUsingItem()) bot.interaction.interactItem(bot.player, Hand.OFF_HAND);
        bot.input.use = bot.player.isUsingItem();
    }

    private void lowerShield(BotController bot) {
        if (bot.player == null || bot.interaction == null || !bot.player.isUsingItem()
                || !bot.player.getActiveItem().isOf(Items.SHIELD)) return;
        bot.interaction.stopUsingItem(bot.player);
        bot.input.use = false;
    }

    @Override
    public void stop(BotController bot) {
        lowerShield(bot);
        stopCharge(bot);
        jumping = false;
        bot.breaker.stop(bot);
        chase.reset();
        swapBack(bot);
        stapTicks = 0;
    }

    private void swapBack(BotController bot) {
        if (returnSlot >= 0 && bot.player != null) bot.player.getInventory().setSelectedSlot(returnSlot);
        returnSlot = -1;
    }

    private static int axeSlot(BotController bot) {
        for (int i = 0; i < 9; i++) {
            if (bot.player.getInventory().getStack(i).isIn(ItemTags.AXES)) return i;
        }
        return -1;
    }

    private static boolean holdsSpear(BotController bot) {
        return bot.player.getMainHandStack().contains(DataComponentTypes.PIERCING_WEAPON);
    }

    /** Zwykły cios; włócznią trzeba pchnąć osobną akcją, bo serwer ignoruje nią zwykły atak. */
    private void strike(BotController bot, LivingEntity t) {
        var spear = bot.player.getMainHandStack().get(DataComponentTypes.PIERCING_WEAPON);
        if (spear != null) bot.interaction.attackWithPiercingWeapon(spear);
        else bot.interaction.attackEntity(bot.player, t);
    }

    private static void selectSpear(BotController bot) {
        for (int i = 0; i < 9; i++) {
            if (bot.player.getInventory().getStack(i).contains(DataComponentTypes.PIERCING_WEAPON)) {
                bot.player.getInventory().setSelectedSlot(i);
                return;
            }
        }
    }

    private static int swordSlot(BotController bot) {
        for (int i = 0; i < 9; i++) {
            if (bot.player.getInventory().getStack(i).isIn(ItemTags.SWORDS)) return i;
        }
        return -1;
    }

    /** Wind charge pod nogi w skoku, potem spadamy na przeciwnika z maczugą. */
    private boolean windSmash(BotController bot, LivingEntity t) {
        long now = bot.world.getTime();
        if (jumping) { // drugi tick: jesteśmy w powietrzu, rzucamy pod siebie
            jumping = false;
            if (!SurvivalBehavior.hold(bot, Items.WIND_CHARGE)) return false;
            bot.player.setPitch(90f);
            bot.input.jump = true;
            bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
            bot.inventory.selectWeapon(bot);
            smashUntil = now + 60;
            nextSmash = now + 120;
            return true;
        }
        if (SurvivalBehavior.swordInHand(bot) || now < nextSmash || visibleTicks <= REACTION || !bot.player.isOnGround()
                || bot.player.isTouchingWater() || bot.player.getHealth() <= 8
                || Math.hypot(t.getX() - bot.player.getX(), t.getZ() - bot.player.getZ()) > 3.5
                || Math.abs(t.getY() - bot.player.getY()) > 1.5
                || SurvivalBehavior.find(bot, Items.MACE) < 0
                || SurvivalBehavior.find(bot, Items.WIND_CHARGE) < 0) return false;
        for (int up = 2; up <= 6; up++) { // pod sufitem nie ma sensu
            if (!bot.world.getBlockState(bot.player.getBlockPos().up(up)).isAir()) return false;
        }
        lowerShield(bot);
        bot.input.jump = true;
        jumping = true;
        return true;
    }

    /** Szarża włócznią: z daleka biegniemy na przeciwnika, trzymając PPM. */
    private boolean spearCharge(BotController bot, LivingEntity t, double gap) {
        long now = bot.world.getTime();
        if (!charging) {
            if (now < nextCharge || visibleTicks <= REACTION || gap < 6 || gap > 14
                    || Math.abs(t.getY() - bot.player.getY()) > 1.5 || !bot.player.isOnGround()
                    || bot.player.getHealth() <= 8 || !clearAhead(bot, t)) return false;
            lowerShield(bot);
            bot.inventory.selectWeapon(bot);
            if (bot.config.weapon == BotConfig.Weapon.AUTO) selectSpear(bot);
            if (!holdsSpear(bot)) return false;
            bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
            if (!bot.player.isUsingItem()) return false;
            charging = true;
            chargeTicks = 0;
        }
        if (!bot.player.isUsingItem() || ++chargeTicks > 50 || gap < 2 || !clearAhead(bot, t)) {
            stopCharge(bot);
            return false;
        }
        Look.at(bot.player, t.getBoundingBox().getCenter(), 25f);
        bot.input.use = bot.input.forward = bot.input.sprint = true;
        return true;
    }

    private boolean clearAhead(BotController bot, LivingEntity t) {
        Vec3d dir = t.getEntityPos().subtract(bot.player.getEntityPos()).multiply(1, 0, 1).normalize();
        BlockPos next = BlockPos.ofFloored(bot.player.getEntityPos().add(dir.multiply(1.2)).add(0, 0.1, 0));
        return bot.player.canSee(t) && (Terrain.safeToStep(bot.world, next) || Terrain.safeToStep(bot.world, next.up()));
    }

    private void stopCharge(BotController bot) {
        if (!charging) return;
        charging = false;
        if (bot.world == null || bot.player == null || bot.interaction == null) return;
        nextCharge = bot.world.getTime() + 60;
        if (bot.player.isUsingItem()) bot.interaction.stopUsingItem(bot.player);
        bot.input.use = false;
    }

    /**
     * Attribute swap: zmiana na siekierę i cios w tym samym ticku. Serwer liczy jeszcze
     * obrażenia i naładowanie miecza, a siekiera wyłącza tarczę.
     */
    private void hit(BotController bot, LivingEntity t) {
        int swap = t.isBlocking() ? axeSlot(bot) : -1;
        if (swap >= 0) followUp = true; // stun: drugi cios zaraz po zbiciu tarczy
        else if (bot.player.fallDistance > 1.5 && SurvivalBehavior.find(bot, Items.MACE) >= 0
                && SurvivalBehavior.find(bot, Items.MACE) < 9) swap = SurvivalBehavior.find(bot, Items.MACE);
        int held = bot.player.getInventory().getSelectedSlot();
        if (swap >= 0 && swap != held) {
            bot.player.getInventory().setSelectedSlot(swap);
            returnSlot = held; // wracamy w następnym ticku
        }
        strike(bot, t);
    }

    /** Ruch w walce z graczem: W/S zależnie od dystansu i s-tapu, A/D to strafe. */
    private void duelMove(BotController bot, double dist, boolean spear) {
        if (--strafeTicks <= 0) { // bok, prosto, bok...
            strafeSide = strafeSide == 0 ? (random.nextBoolean() ? 1 : -1) : 0;
            strafeTicks = 12 + random.nextInt((int) bot.learning.current[0]);
        }
        if (strafeSide != 0 && !safeSide(bot, strafeSide)) strafeSide = -strafeSide;
        if (strafeSide != 0 && dist <= 3.2 && safeSide(bot, strafeSide)) {
            bot.input.right = strafeSide > 0;
            bot.input.left = strafeSide < 0;
        }
        if (stapTicks > 0) { // s-tap: chwila S, potem sprint od nowa (mocniejszy odrzut)
            stapTicks--;
            bot.input.back = safeSide(bot, 0);
            bot.player.setSprinting(false);
            return;
        }
        // Zawsze napieramy: nie trzymamy dystansu i nie czekamy na cios przeciwnika
        double wanted = spear ? 3.3 : tactic == Brain.Tactic.KARANIE ? 1.8 : 2.2;
        if (dist > wanted) {
            bot.input.forward = true;
            bot.input.sprint = !critNext || tactic == Brain.Tactic.KARANIE;
        } else if (dist < wanted - 0.5) {
            bot.input.back = safeSide(bot, 0);
        }
    }

    /** Czy krok w bok (1 prawo, -1 lewo) albo w tył (0) nie zrzuci nas w przepaść. */
    private boolean safeSide(BotController bot, int side) {
        double yaw = Math.toRadians(bot.player.getYaw());
        Vec3d forward = new Vec3d(-Math.sin(yaw), 0, Math.cos(yaw));
        Vec3d dir = side == 0 ? forward.multiply(-1) : new Vec3d(-forward.z * side, 0, forward.x * side);
        Vec3d next = bot.player.getEntityPos().add(dir.multiply(0.8));
        BlockPos p = BlockPos.ofFloored(next.x, bot.player.getY() + 0.1, next.z);
        return !bot.player.isOnGround() || Terrain.safeToStep(bot.world, p) || Terrain.safeToStep(bot.world, p.up());
    }

    @Override
    public void tick(BotController bot) {
        LivingEntity t = bot.sensors.target;
        if (t == null) { search(bot); return; }
        last = t;
        lastSeen = t.getBlockPos();
        seenAt = bot.world.getTime();
        visibleTicks++;
        swapBack(bot);
        // Naciągnięty łuk/kusza też blokuje ciosy: najpierw zmiana broni, potem puszczamy
        if (bot.player.isUsingItem() && (bot.player.getActiveItem().isOf(Items.BOW)
                || bot.player.getActiveItem().isOf(Items.CROSSBOW))) {
            bot.inventory.selectWeapon(bot);
            bot.interaction.stopUsingItem(bot.player);
            bot.input.use = false;
        }
        if (t instanceof net.minecraft.entity.player.PlayerEntity rival) {
            bot.learning.engaged(rival, bot.world.getTime());
        }

        if (water != null && bot.world.getTime() >= scoopAt) { scoop(bot); return; }

        // Pajęczyna zasłania przeciwnika: zmywamy ją wodą (miecz tylko, gdy brak wiadra)
        BlockHitResult cover = ray(bot, aimPoint(bot, t), RaycastContext.FluidHandling.NONE);
        if (cover.getType() == HitResult.Type.BLOCK && !cover.getBlockPos().equals(trap)
                && bot.world.getBlockState(cover.getBlockPos()).isOf(Blocks.COBWEB)
                && bot.breaker.inReach(bot, cover.getBlockPos())) {
            if (water != null) return; // czekamy, aż woda zadziała
            if (SurvivalBehavior.find(bot, Items.WATER_BUCKET) >= 0) { pour(bot, cover); return; }
            if (bot.breaker.tick(bot, cover.getBlockPos())) return;
        }
        // Pułapki tylko na życzenie i nigdy, gdy można już uderzyć
        if (bot.config.traps && Sensors.reachDistance(bot, t) > ATTACK_REACH
                && (placeTrap(bot, t) || pourLava(bot, t))) return;

        // Daleko albo na innej wysokości: gonimy (kopanie i słupek)
        double gap = Sensors.reachDistance(bot, t);
        boolean lava = SurvivalBehavior.lavaFight(bot, t);
        // Stun slam: jesteśmy w powietrzu nad przeciwnikiem i mamy maczugę na pasku
        int slamSlot = SurvivalBehavior.find(bot, Items.MACE);
        boolean dive = slamSlot >= 0 && slamSlot < 9 && bot.player.getY() - t.getY() > 1.15
                && bot.player.getVelocity().y < 0 && gap < 4.8;
        boolean airSmash = !bot.player.isOnGround() && (bot.world.getTime() < smashUntil || dive);
        boolean auto = bot.config.pvp && bot.config.weapon == BotConfig.Weapon.AUTO;
        if (!lava && (bot.config.weapon == BotConfig.Weapon.SPEAR || auto) && spearCharge(bot, t, gap)) {
            chase.reset();
            return;
        }
        if (!lava && !airSmash && (gap > 5 || (gap > ATTACK_REACH && Math.abs(t.getY() - bot.player.getY()) >= 2))) {
            jumping = false;
            lowerShield(bot);
            chase.go(bot, t.getBlockPos());
            return;
        }
        chase.reset();
        bot.breaker.stop(bot);
        // W ./aipvp (broń auto) skaczemy, gdy maczuga leży na pasku: cios podmienia ją w locie
        int mace = SurvivalBehavior.find(bot, Items.MACE);
        if (!lava && (bot.config.weapon == BotConfig.Weapon.MACE || (auto && mace >= 0 && mace < 9))
                && windSmash(bot, t)) return;
        bot.inventory.selectWeapon(bot);
        ticks++;
        boolean spear = holdsSpear(bot);
        double reach = spear ? JAB_REACH : ATTACK_REACH;

        double dist = Sensors.reachDistance(bot, t);
        Vec3d watched = bot.gaze.combat(bot.player.getEyePos(), aimPoint(bot, t), bot.world.getTime());
        Vec3d point = aim.apply(bot.player.getEyePos(), watched, t.getWidth());
        float aimError = Look.at(bot.player, point, 25f);
        // Siekiera lub maczuga zbije tarczę albo mocno uderzy: nie czekamy, atakujemy
        boolean breaker = t.getMainHandStack().isIn(ItemTags.AXES) || t.getMainHandStack().isOf(Items.MACE);
        boolean ready = bot.player.getAttackCooldownProgress(0.5f) >= (breaker && dist < 3.5 ? 0.8f : 0.95f);

        // Włócznia pcha tylko z pełnym naładowaniem i nie z bliska
        if (spear) ready = bot.player.getAttackCooldownProgress(0f) >= 1f
                && Sensors.reachDistance(bot, t) >= JAB_MIN;
        // Shield stun: tarcza w górze i mamy siekierę, więc bijemy od razu, bez ładowania
        boolean stun = t.isBlocking() && axeSlot(bot) >= 0 && dist <= ATTACK_REACH;
        if (stun) { ready = true; reach = ATTACK_REACH; }
        // Spadanie z maczugą: nie bijemy w drodze w górę, uderzamy dopiero przy spadaniu
        if (airSmash && !stun) ready = bot.player.fallDistance > 1.5;

        // Przy 4 sercach lub mniej nie skaczemy po kryty, tylko gramy s-tapem
        boolean low = bot.player.getHealth() <= 8;
        boolean rival = t instanceof net.minecraft.entity.player.PlayerEntity;
        boolean canCrit = !lava && !bot.player.isTouchingWater() && !bot.player.isClimbing()
                && bot.world.getBlockState(bot.player.getBlockPos().up(2)).isAir();
        boolean crit = canCrit && critNext && !low && !t.isBlocking();
        boolean falling = !bot.player.isOnGround() && bot.player.getVelocity().y < -0.08;
        if (rival) {
            tactic = Brain.decide(bot, t);
            bot.tactic = tactic.name();
            critNext = Brain.crit;               // rodzaj ciosu też wybiera nauka
            crit = canCrit && critNext && !low && !t.isBlocking();
        } else {
            tactic = Brain.Tactic.NEUTRAL;
        }
        // Tarcza w górze, dopóki cios się ładuje; opuszczamy ją tuż przed uderzeniem
        boolean guard = !airSmash && (rival || lava) && !ready && !breaker && !followUp && dist <= 3.8;
        if (guard) raiseShield(bot);
        else lowerShield(bot);
        // Stun po zbiciu tarczy: bez czekania na naładowanie
        if (followUp && returnSlot < 0) {
            followUp = false;
            if (dist <= ATTACK_REACH) {
                int sword = spear ? swordSlot(bot) : -1; // włócznia nie jest jeszcze naładowana
                // Stun slam: tarcza zbita siekierą, drugi cios w tym samym locie maczugą
                if (bot.player.fallDistance > 1.5 && slamSlot >= 0 && slamSlot < 9) sword = slamSlot;
                if (sword >= 0) {
                    returnSlot = bot.player.getInventory().getSelectedSlot();
                    bot.player.getInventory().setSelectedSlot(sword);
                }
                strike(bot, t);
                bot.player.swingHand(Hand.MAIN_HAND);
            }
        }
        // Cios czeka za długo: odpuszczamy kryta i nie wymagamy idealnego celownika
        readyTicks = ready && dist <= reach + 0.3 ? readyTicks + 1 : 0;
        boolean overdue = readyTicks > 2; // nie czekamy na idealnego kryta
        if (overdue || airSmash || stun || spear) crit = false;
        if (crit && ready && dist <= ATTACK_REACH) {
            bot.player.setSprinting(false);
            if (bot.player.isOnGround()) bot.input.jump = true;
        }

        if (dist <= reach && ready && (!crit || falling) && visibleTicks > REACTION
                && (stun || airSmash || bot.world.getTime() >= nextAttack)
                && (aim.missing() ? aimError < 8f // pudło: czekamy, aż kamera zjedzie obok
                        : !bot.gaze.distracted() && aimingAt(bot, t, reach))) {
            readyTicks = 0;
            if (!aim.missing()) { // przy pudle tylko zamach w powietrze
                hit(bot, t);
                if (rival) stapTicks = STAP_TICKS;
                if (airSmash) smashUntil = 0;
            }
            nextAttack = bot.world.getTime() + 8 + random.nextInt(5);
            bot.player.swingHand(Hand.MAIN_HAND);
            aim.onSwing();
            critNext = random.nextDouble() < CRIT_CHANCE;
        }

        if (bot.config.debug && bot.world.getTime() % 20 == 0) {
            BotController.say(String.format("dystans %.2f | naładowanie %.2f | celownik %s (błąd %.0f) | widzi %d | %s | slot %d",
                    dist, bot.player.getAttackCooldownProgress(0.5f), aimingAt(bot, t, reach) ? "tak" : "nie", aimError,
                    visibleTicks, tactic, bot.player.getInventory().getSelectedSlot() + 1));
        }

        boolean airborne = !bot.player.isOnGround() && !bot.player.isTouchingWater() && !lava;
        if (lava) { // w lawie bez przerwy napieramy
            bot.input.forward = dist > 1.8;
            bot.input.sprint = true;
            bot.input.jump = t.getY() >= bot.player.getY() - 0.5;
        } else if (airSmash) { // w locie sterujemy nad przeciwnika
            bot.input.forward = Math.hypot(t.getX() - bot.player.getX(), t.getZ() - bot.player.getZ()) > 0.8;
        } else if (rival) {
            duelMove(bot, dist, spear);
            if (airborne && crit) bot.input.sprint = false;
        } else if (t instanceof CreeperEntity && !ready) {
            bot.navigator.backOff(bot, t.getEntityPos());    // hit & run
        } else if (dist > bot.learning.current[1]) {
            bot.navigator.move(bot, t.getEntityPos(), !ready);
        } else if (dist < 1.8) {
            bot.navigator.fleeFrom(bot, t.getEntityPos());
        } else {
            // Uniki: krok w bok, zmiana strony co 1,5 s
            Vec3d to = t.getEntityPos().subtract(bot.player.getEntityPos()).normalize();
            double side = (ticks / (int) bot.learning.current[0]) % 2 == 0 ? 1 : -1;
            bot.navigator.move(bot, bot.player.getEntityPos().add(-to.z * side * 2, 0, to.x * side * 2), false);
        }
    }
}
