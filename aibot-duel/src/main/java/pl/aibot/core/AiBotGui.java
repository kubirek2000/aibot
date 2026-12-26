package pl.aibot.core;

import main.walksy.lib.api.WalksyLibApi;
import main.walksy.lib.api.config.Config;
import main.walksy.lib.api.config.PathUtils;
import main.walksy.lib.api.config.option.Category;
import main.walksy.lib.api.config.option.OptionGroup;
import main.walksy.lib.api.config.option.Options;
import main.walksy.lib.core.gui.WalksyLibPanelScreen;
import net.minecraft.client.MinecraftClient;

/** GUI bota (WalksyLib). Otwieranie: klawisz (domyślnie prawy Shift), Mod Menu albo ./aigui. */
public final class AiBotGui implements WalksyLibApi {
    private static final String MOD_ID = "aibot"; // musi być takie jak "id" w fabric.mod.json
    private static boolean openRequested;

    /** Ekran otwieramy w następnym ticku, bo czat po wysłaniu wiadomości zamyka bieżący ekran. */
    static void requestOpen() { openRequested = true; }

    public static void tick(MinecraftClient client) {
        if (!openRequested || client.currentScreen != null) return;
        openRequested = false;
        client.setScreen(new WalksyLibPanelScreen(null, "AI Bot").preselect(MOD_ID));
    }

    @Override
    public Config define() {
        BotController bot = BotController.INSTANCE;
        BotConfig cfg = bot.config;
        Duels duels = bot.duels;

        AiBotKeys.register();
        Category.Builder queues = Category.builder("Tryby kolejek");
        OptionGroup.Builder quick = OptionGroup.builder("Wejdź na tryb (klika miecz)");
        for (String mode : Duels.MODES) {
            quick.option(Options.ofButton(mode, inGame(() -> duels.joinMode(bot, mode))).build());
        }
        quick.option(Options.ofButton("Bot wybiera sam", inGame(() -> duels.joinMode(bot, "auto"))).build());
        queues.group(quick.build());
        for (QueueProfile profile : QueueProfile.ALL) {
            queues.group(profile.options(inGame(() -> profile.start(bot))));
        }

        OptionGroup.Builder keys = OptionGroup.builder("Klawisze");
        for (AiBotKeys.Bind bind : AiBotKeys.binds) {
            keys.option(Options.ofKeybind(bind.label(), bind.key()).build());
        }

        // Akcje to przyciski: nie zapisują się w pliku, więc bot nie włączy się sam po starcie gry
        return Config.builder()
            .path(PathUtils.ofConfigDir("aibot-gui"))
            .onSave(duels::save)
            .category(Category.builder("Bot")
                .group(OptionGroup.builder("Sterowanie")
                    .option(Options.ofButton("Włącz bota", inGame(bot::enable)).build())
                    .option(Options.ofButton("Wyłącz bota", inGame(() -> bot.disable("GUI"))).build())
                    .option(Options.ofButton("PvP: włącz / wyłącz", inGame(() -> bot.pvp(!cfg.pvp))).build())
                    .option(Options.ofButton("Progres: włącz / wyłącz", inGame(() -> bot.progress(!cfg.progress))).build())
                    .build())
                .group(OptionGroup.builder("Cele ataku")
                    .option(Options.ofButton("Tylko moby", inGame(() -> target(BotConfig.TargetMode.MOBS))).build())
                    .option(Options.ofButton("Tylko gracze", inGame(() -> target(BotConfig.TargetMode.PLAYERS))).build())
                    .option(Options.ofButton("Wszyscy", inGame(() -> target(BotConfig.TargetMode.ALL))).build())
                    .option(Options.ofButton("Nikt", inGame(() -> target(BotConfig.TargetMode.NONE))).build())
                    .build())
                .group(OptionGroup.builder("Informacje")
                    .option(Options.ofButton("Status na czacie", inGame(() -> BotController.say(bot.status()))).build())
                    .option(Options.ofButton("Statystyki na czacie", inGame(() -> BotController.say(bot.learning.stats()))).build())
                    .option(Options.ofBoolean("Podgląd walki", () -> cfg.debug, false, v -> cfg.debug = v).build())
                    .build())
                .build())
            .category(queues.build())
            .category(Category.builder("Klawisze").group(keys.build()).build())
            .category(Category.builder("Kolejka i duele")
                .group(OptionGroup.builder("Ogólne")
                    .option(Options.ofButton("Stop kolejki", inGame(() -> duels.queueCommandLine(bot, "off"))).build())
                    .build())
                .group(OptionGroup.builder("Duele")
                    .option(Options.ofBoolean("Akceptuj zaproszenia", duels::autoAccept, true, duels::setAutoAccept).build())
                    .option(Options.ofString("Komenda akceptacji", duels::acceptCommand, "/duel accept {nick}", duels::setAcceptCommand).build())
                    .build())
                .build())
            .build();
    }

    private static void target(BotConfig.TargetMode mode) {
        BotController.INSTANCE.config.targetMode = mode;
        BotController.say("Cele: " + mode);
    }

    /** Przyciski działają tylko w świecie (z Mod Menu można wejść także z menu głównego). */
    private static Runnable inGame(Runnable action) {
        return () -> {
            if (MinecraftClient.getInstance().player != null) action.run();
        };
    }
}
