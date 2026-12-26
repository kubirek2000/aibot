package pl.aibot.core;

import main.walksy.lib.api.config.option.OptionGroup;
import main.walksy.lib.api.config.option.Options;

import java.util.Locale;

/** Jedna kolejka ustawiana w GUI: gdzie klikać i na jaki tryb wejść. */
final class QueueProfile {
    enum Entry {
        KOMENDA("Komenda"), MIECZ("Miecz z paska"), SLOT("Slot z paska");
        private final String label;
        Entry(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    enum Mode {
        SWORD("Sword"), AXE("Axe"), UHC("UHC"), NODEBUFF("NoDebuff"), SMP("SMP"), WLASNY("Własny");
        private final String label;
        Mode(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    static final QueueProfile[] ALL = {
            new QueueProfile(1, Mode.SWORD), new QueueProfile(2, Mode.AXE),
            new QueueProfile(3, Mode.UHC), new QueueProfile(4, Mode.NODEBUFF)};

    final int number;
    private final Mode defaultMode;
    private Entry entry = Entry.KOMENDA;
    private Mode mode;
    private String command = "/queue";
    private int slot = 1;
    private String menu = "";

    private QueueProfile(int number, Mode mode) {
        this.number = number;
        this.defaultMode = mode;
        this.mode = mode;
    }

    OptionGroup options(Runnable start) {
        return OptionGroup.builder("Kolejka " + number)
                .option(Options.ofEnum("Tryb", () -> mode, defaultMode, v -> mode = v, Mode.class).build())
                .option(Options.ofEnum("Jak wejść", () -> entry, Entry.KOMENDA, v -> entry = v, Entry.class).build())
                .option(Options.ofString("Komenda", () -> command, "/queue", v -> command = v).build())
                .option(Options.ofNumber("Slot", () -> slot, 1, v -> slot = v).range(1, 9, 1).build())
                .option(Options.ofString("Własna ścieżka w menu", () -> menu, "", v -> menu = v).build())
                .option(Options.ofButton("Start", start).build())
                .build();
    }

    void start(BotController bot) {
        if (bot.duels.inMatch()) {
            BotController.say("Trwa mecz, kolejkę zmienisz po nim");
            return;
        }
        String path = menu.trim();
        if (path.isEmpty() && mode != Mode.WLASNY) path = mode.label;
        String cmd = switch (entry) {
            case MIECZ -> "@miecz";
            case SLOT -> "@slot" + slot;
            // {tryb} w komendzie zamienia się na nazwę trybu, np. "/queue {tryb}"
            case KOMENDA -> command.trim().replace("{tryb}", mode.label.toLowerCase(Locale.ROOT));
        };
        if (cmd.isEmpty() || (entry == Entry.KOMENDA && cmd.startsWith("@"))) {
            BotController.say("Kolejka " + number + ": popraw pole Komenda");
            return;
        }
        if (bot.duels.active()) bot.duels.stop(bot);
        bot.duels.useQueue(cmd, path);
        bot.duels.queueCommandLine(bot, "");
    }
}
