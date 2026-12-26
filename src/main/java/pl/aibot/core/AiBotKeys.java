package pl.aibot.core;

import main.walksy.lib.api.config.value.WLKeyMapping;
import net.minecraft.client.MinecraftClient;

/** Klawisze bota. Widać je w GUI i w zwykłych ustawieniach sterowania Minecrafta. */
public final class AiBotKeys {
    private static final int UNBOUND = -1;
    private static final int RIGHT_SHIFT = 344; // GLFW

    record Bind(String label, WLKeyMapping key, Runnable action, boolean needsWorld) {}

    static Bind[] binds;

    /**
     * Musi być wywołane przy starcie gry. WalksyLib może zbudować GUI jeszcze przed startem naszego moda,
     * więc rejestrujemy przy pierwszym wywołaniu (z GUI albo z AiBotClient).
     */
    public static void register() {
        if (binds != null) return;
        BotController bot = BotController.INSTANCE;
        binds = new Bind[]{
                bind("Otwórz GUI", RIGHT_SHIFT, AiBotGui::requestOpen, false),
                bind("Bot: włącz / wyłącz", UNBOUND, () -> {
                    if (bot.isEnabled()) bot.disable("klawisz");
                    else bot.enable();
                }, true),
                bind("PvP: włącz / wyłącz", UNBOUND, () -> bot.pvp(!bot.config.pvp), true),
                bind("Progres: włącz / wyłącz", UNBOUND, () -> bot.progress(!bot.config.progress), true),
                bind("Kolejka 1", UNBOUND, () -> QueueProfile.ALL[0].start(bot), true),
                bind("Kolejka 2", UNBOUND, () -> QueueProfile.ALL[1].start(bot), true),
                bind("Kolejka 3", UNBOUND, () -> QueueProfile.ALL[2].start(bot), true),
                bind("Kolejka 4", UNBOUND, () -> QueueProfile.ALL[3].start(bot), true),
                bind("Stop kolejki", UNBOUND, () -> bot.duels.queueCommandLine(bot, "off"), true),
                bind("Zmień cele ataku", UNBOUND, () -> {
                    BotConfig.TargetMode[] all = BotConfig.TargetMode.values();
                    bot.config.targetMode = all[(bot.config.targetMode.ordinal() + 1) % all.length];
                    BotController.say("Cele: " + bot.config.targetMode);
                }, true)};
    }

    private static Bind bind(String label, int key, Runnable action, boolean needsWorld) {
        return new Bind(label, WLKeyMapping.create("AI Bot: " + label, key, "AI Bot"), action, needsWorld);
    }

    public static void tick(MinecraftClient client) {
        for (Bind b : binds) {
            boolean pressed = false;
            while (b.key().consumeClick()) pressed = true;
            if (pressed && (!b.needsWorld() || client.player != null)) b.action().run();
        }
    }
}
