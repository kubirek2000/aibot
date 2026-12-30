package pl.aibot.core;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.text.Text;
import pl.aibot.behavior.*;
import pl.aibot.nav.Navigator;
import pl.aibot.util.*;

import java.util.List;

/** Serce bota: maszyna stanów z priorytetami, wywoływana co tick. */
public class BotController {
    public static final BotController INSTANCE = new BotController();

    public final BotConfig config = new BotConfig();
    public final InputController input = new InputController();
    public final Navigator navigator = new Navigator();
    public final Gaze gaze = new Gaze();
    public final BlockBreaker breaker = new BlockBreaker();
    public final InventoryManager inventory = new InventoryManager();
    public final Sensors sensors = new Sensors();
    public final Duels duels = new Duels();
    public final AutoToggle toggle = new AutoToggle();
    private int awayTicks;
    public String tactic = "-";           // ostatnia decyzja w walce

    // Aktualizowane na początku każdego ticku
    public MinecraftClient mc;
    public ClientPlayerEntity player;
    public ClientWorld world;
    public ClientPlayerInteractionManager interaction;

    private final AutoBehavior auto = new AutoBehavior();
    private final RepairBehavior repair = new RepairBehavior();
    public long retreatUntil;             // do kiedy uciekamy (czas świata)
    public final Learning learning = new Learning();
    private boolean enabled, dead;
    private Behavior active;
    private ClientWorld lastWorld;

    /** Kolejność listy = priorytet. */
    private final List<Behavior> behaviors = List.of(
            new ExplosionBehavior(),
            new SurvivalBehavior(),
            new EvadeBehavior(),
            new PotionBehavior(),
            new GadgetBehavior(),
            new EatBehavior(),
            new FleeBehavior(),
            repair,
            new DefenseBehavior(),
            new CombatBehavior(),
            new MiningBehavior(),
            auto,
            new FollowBehavior());

    public void enable() {
        if (enabled) return;
        enabled = true;
        lastWorld = null;
        say("Bot WŁĄCZONY");
    }

    /** Pełny reset: stan, ścieżka, kopanie, używanie przedmiotu i wszystkie klawisze. */
    public void disable(String reason) {
        if (!enabled) return;
        toggle.set(this, false);
        enabled = false;
        duels.stop(this);
        if (config.pvp) config.targetMode = BotConfig.TargetMode.MOBS;
        pvpExtras(false);
        config.pvp = false;
        resetActions();
        say("Bot WYŁĄCZONY (" + reason + ")");
    }

    public boolean isEnabled() { return enabled; }

    void resetActions() {
        if (active != null) active.stop(this);
        active = null;
        navigator.reset();
        navigator.clearObstacle();
        if (MinecraftClient.getInstance().player == null) { player = null; interaction = null; }
        breaker.stop(this);
        if (player != null && interaction != null && player.isUsingItem()) interaction.stopUsingItem(player);
        input.releaseAll(MinecraftClient.getInstance());
    }

    public void tick(MinecraftClient client) {
        if (!enabled) return;
        mc = client;
        player = client.player;
        world = client.world;
        interaction = client.interactionManager;
        if (player == null || world == null || interaction == null) {
            // Zmiana serwera trwa chwilę; po minucie bez gry uznajemy, że to rozłączenie
            if (duels.active() && ++awayTicks > 1200) disable("rozłączono");
            return;
        }
        awayTicks = 0;

        if (player.getHealth() <= 0) {
            if (config.progress && !duels.active() && !toggle.on()) {
                if (!dead) { // raz na śmierć
                    auto.died(this);
                    resetActions();
                    dead = true;
                }
                player.requestRespawn();
                return;
            }
            if (duels.active()) { duels.botDied(this); return; }
            learning.botDied(world.getTime());
            if (toggle.on()) { toggle.stopFight(this, "śmierć"); player.requestRespawn(); return; }
            disable("śmierć postaci"); return;
        }
        dead = false;
        if (player.isSpectator() && !duels.active() && !toggle.on()) { disable("tryb obserwatora"); return; }
        if (world != lastWorld) {
            resetActions();
            behaviors.forEach(Behavior::newWorld);
            retreatUntil = 0;
            lastWorld = world;
        } // zmiana wymiaru/świata

        if (duels.tick(this)) return; // lobby, menu kolejki, czekanie na mecz
        if (toggle.tick(this)) return; // ./aiauto: poza meczem nic nie robimy

        // Otwarty ekwipunek lub skrzynia: nie przeszkadzamy graczowi
        if (client.currentScreen instanceof HandledScreen<?> && !auto.ownsScreen()) { resetActions(); return; }

        input.clear();
        sensors.update(this);
        if (!player.isUsingItem() && !auto.isCrafting() && !repair.isRepairing()) inventory.tick(this);

        inventory.totem(this);

        // Po wygranej
        if (learning.checkWin(world.getTime())) {
            // Po zabójstwie, gdy w pobliżu nikogo nie ma: koniec polowania na ludzi, tylko chodzimy
            if (!Sensors.playerNearby(this, 30)) roam();
        }
        Behavior next = null;
        for (Behavior b : behaviors) {
            if (b.canRun(this)) { next = b; break; }
        }
        if (next != active) {
            if (active != null) active.stop(this);
            navigator.reset();
            active = next;
        }
        if (active != null) active.tick(this);
        else if (player.isOnGround()) glanceAround();
        navigator.floatInWater(this);
        input.apply(client);
    }

    private void roam() {
        if (config.pvp) return; // w ./aipvp dalej szukamy ludzi
        if (config.targetMode != BotConfig.TargetMode.PLAYERS && config.targetMode != BotConfig.TargetMode.ALL) return;
        config.targetMode = BotConfig.TargetMode.NONE;
        config.goal = BotConfig.Goal.EXPLORE;
        config.follow = null;
        if (duels.active()) duels.roam();
        else say("Nikogo w pobliżu, przestaję atakować graczy (wróć: ./aitarget players)");
    }

    /** Jedna komenda: tylko gracze, tylko walka i wszystko, co w niej pomaga. */
    public void pvp(boolean on) {
        if (on) {
            duels.stop(this);
            enable();
            config.follow = null;
            config.focus = false;          // w pościgu wolno kopać i budować słupek
            config.breakObstacles = true;
        }
        pvpExtras(on);
        config.pvp = on;
        if (on) config.progress = false;
        config.targetMode = on ? BotConfig.TargetMode.PLAYERS : BotConfig.TargetMode.MOBS;
        config.goal = BotConfig.Goal.IDLE;
        say(on ? "Tryb PvP: WŁĄCZONY (wyłącz: ./aipvp off)" : "Tryb PvP: WYŁĄCZONY");
    }

    private boolean oldTraps, oldBow, oldBlast;

    /** ./aipvp włącza wszystkie dodatki do walki; po wyłączeniu wracają poprzednie ustawienia. */
    private void pvpExtras(boolean on) {
        if (on) {
            if (!config.pvp) { // nie nadpisujemy zapisu przy drugim ./aipvp
                oldTraps = config.traps;
                oldBow = config.bow;
                oldBlast = config.blast;
            }
            config.traps = config.bow = config.blast = true;
        } else if (config.pvp) {
            config.traps = oldTraps;
            config.bow = oldBow;
            config.blast = oldBlast;
        }
    }

    /** Zbieranie jedzenia i sprzętu; z graczami nie walczy. */
    public void progress(boolean on) {
        if (on) {
            duels.stop(this);
            enable();
            pvpExtras(false);
            config.pvp = false;
            config.follow = null;
            config.focus = false;
            config.breakObstacles = true;
            config.targetMode = BotConfig.TargetMode.MOBS;
        }
        config.progress = on;
        config.goal = on ? BotConfig.Goal.AUTO : BotConfig.Goal.IDLE;
        say(on ? "Tryb progresu: WŁĄCZONY (wyłącz: ./aiprogress off)" : "Tryb progresu: WYŁĄCZONY");
    }

    /** Zużyta zbroja: odskakujemy i naprawiamy zamiast atakować. */
    public boolean retreating() { return repair.isActive(); }

    public String status() {
        BotState s = active == null ? BotState.BEZCZYNNY : active.state();
        String target = sensors.target == null || !enabled ? "-" : sensors.target.getName().getString();
        return (enabled ? "włączony" : "wyłączony") + " | stan: " + s + " | cel walki: " + target
                + " | tryb: " + config.targetMode + " | zadanie: " + config.goal
                + " | podąża: " + (config.follow == null ? "-" : config.follow)
                + " | duel/kolejka: " + duels.status() + " | taktyka: " + tactic;
    }

    /** Wiadomość widoczna tylko lokalnie. */
    public static void say(String msg) {
        ClientPlayerEntity p = MinecraftClient.getInstance().player;
        if (p != null) p.sendMessage(Text.literal("§b[AI]§r " + msg), false);
    }

    private float idleYaw, idlePitch;
    private long idleNext;

    /** Gdy bot nic nie robi, co jakiś czas spokojnie rozgląda się po okolicy. */
    private void glanceAround() {
        long now = world.getTime();
        if (now >= idleNext || idleNext - now > 200) {
            idleNext = now + 30 + (long) (Math.random() * 70);
            idleYaw = player.getYaw() + (float) (Math.random() * 140 - 70);
            idlePitch = (float) (Math.random() * 35 - 8);
        }
        double yaw = Math.toRadians(idleYaw + 90), pitch = Math.toRadians(idlePitch);
        pl.aibot.util.Look.at(player, player.getEyePos().add(Math.cos(yaw) * 4,
                -Math.tan(pitch) * 4, Math.sin(yaw) * 4), 12f);
    }
}
