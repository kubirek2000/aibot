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
    public final BlockBreaker breaker = new BlockBreaker();
    public final InventoryManager inventory = new InventoryManager();
    public final Sensors sensors = new Sensors();

    // Aktualizowane na początku każdego ticku
    public MinecraftClient mc;
    public ClientPlayerEntity player;
    public ClientWorld world;
    public ClientPlayerInteractionManager interaction;

    private final AutoBehavior auto = new AutoBehavior();
    private final RepairBehavior repair = new RepairBehavior();
    public long retreatUntil;             // do kiedy uciekamy (czas świata)
    private boolean enabled;
    private Behavior active;
    private ClientWorld lastWorld;

    /** Kolejność listy = priorytet. */
    private final List<Behavior> behaviors = List.of(
            new SurvivalBehavior(),
            new PotionBehavior(),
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
        enabled = false;
        resetActions();
        say("Bot WYŁĄCZONY (" + reason + ")");
    }

    private void resetActions() {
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
        if (player == null || world == null || interaction == null) return;

        if (player.getHealth() <= 0) { disable("śmierć postaci"); return; }
        if (player.isSpectator()) { disable("tryb obserwatora"); return; }
        if (world != lastWorld) { resetActions(); lastWorld = world; } // zmiana wymiaru/świata

        // Otwarty ekwipunek lub skrzynia: nie przeszkadzamy graczowi
        if (client.currentScreen instanceof HandledScreen<?> && !auto.ownsScreen()) { resetActions(); return; }

        input.clear();
        sensors.update(this);
        if (!player.isUsingItem() && !auto.isCrafting() && !repair.isRepairing()) inventory.tick(this);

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
        navigator.floatInWater(this);
        input.apply(client);
    }

    public String status() {
        BotState s = active == null ? BotState.BEZCZYNNY : active.state();
        String target = sensors.target == null || !enabled ? "-" : sensors.target.getName().getString();
        return (enabled ? "włączony" : "wyłączony") + " | stan: " + s + " | cel walki: " + target
                + " | tryb: " + config.targetMode + " | zadanie: " + config.goal
                + " | podąża: " + (config.follow == null ? "-" : config.follow);
    }

    /** Wiadomość widoczna tylko lokalnie. */
    public static void say(String msg) {
        ClientPlayerEntity p = MinecraftClient.getInstance().player;
        if (p != null) p.sendMessage(Text.literal("§b[AI]§r " + msg), false);
    }
}
