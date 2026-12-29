package pl.aibot.core;

import net.minecraft.util.Identifier;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;

import java.util.Locale;

/** Parser komend ./ai... wpisywanych na czacie. */
public final class ChatCommands {
    private ChatCommands() {}

    /** Zwraca false dla komend bota, więc nie trafiają na serwer (także literówki). */
    public static boolean allow(String message) {
        String msg = message.trim();
        if (!msg.toLowerCase(Locale.ROOT).startsWith("./ai")) return true;
        try {
            handle(BotController.INSTANCE, msg.split("\\s+"));
        } catch (RuntimeException e) {
            // Wyjątek nie może przepuścić wiadomości na czat
            BotController.say("Błąd komendy: " + e.getMessage());
        }
        return false;
    }

    private static void handle(BotController bot, String[] a) {
        BotConfig cfg = bot.config;
        String arg = a.length > 1 ? a[1] : "";
        // Inne tryby wyłączają ./aiauto, żeby się ze sobą nie gryzły
        switch (a[0].toLowerCase(Locale.ROOT)) {
            case "./aipvp", "./aiprogress", "./aiqueue", "./aimode" -> bot.toggle.set(bot, false);
            default -> {}
        }
        switch (a[0].toLowerCase(Locale.ROOT)) {
            case "./aiauto" -> {
                if (!arg.equalsIgnoreCase("on") && !arg.equalsIgnoreCase("off")) {
                    BotController.say("Użycie: ./aiauto <on|off>");
                    return;
                }
                bot.toggle.set(bot, arg.equalsIgnoreCase("on"));
                BotController.say("Auto włączanie walki: " + (bot.toggle.on() ? "WŁĄCZONE" : "WYŁĄCZONE"));
            }
            case "./aigui" -> AiBotGui.requestOpen();
            case "./aion" -> bot.enable();
            case "./aioff" -> bot.disable("komenda");
            case "./aistatus" -> BotController.say(bot.status());
            case "./aitarget" -> {
                try {
                    cfg.targetMode = BotConfig.TargetMode.valueOf(arg.toUpperCase(Locale.ROOT));
                    BotController.say("Cele: " + cfg.targetMode);
                } catch (IllegalArgumentException e) {
                    BotController.say("Użycie: ./aitarget <mobs|players|all|none>");
                }
            }
            case "./aifollow" -> {
                if (arg.isEmpty()) { BotController.say("Użycie: ./aifollow <gracz|off>"); return; }
                cfg.follow = arg.equalsIgnoreCase("off") ? null : arg;
                BotController.say("Podążanie: " + (cfg.follow == null ? "wyłączone" : cfg.follow));
            }
            case "./aitrust" -> {
                if (arg.equalsIgnoreCase("add") && a.length > 2) cfg.trust(a[2]);
                else if (arg.equalsIgnoreCase("remove") && a.length > 2) cfg.untrust(a[2]);
                BotController.say("Zaufani: " + cfg.trusted() + "  (./aitrust add|remove <nick>)");
            }
            case "./aifocus" -> {
                if (!arg.equalsIgnoreCase("on") && !arg.equalsIgnoreCase("off")) {
                    BotController.say("Użycie: ./aifocus <on|off>");
                    return;
                }
                cfg.focus = arg.equalsIgnoreCase("on");
                cfg.breakObstacles = !cfg.focus;
                if (cfg.focus) cfg.goal = BotConfig.Goal.IDLE;
                BotController.say(cfg.focus ? "Skupienie na walce: WŁĄCZONE"
                        : "Skupienie na walce: WYŁĄCZONE (zbieranie: ./aigoal auto)");
            }
            case "./aiqueue" -> bot.duels.queueCommandLine(bot, rest(a));
            case "./aimode" -> bot.duels.joinMode(bot, rest(a));
            case "./aiduel" -> bot.duels.duelCommandLine(bot, rest(a));
            case "./aidebug" -> {
                cfg.debug = !cfg.debug;
                BotController.say("Podgląd walki: " + (cfg.debug ? "włączony" : "wyłączony"));
            }
            case "./aiwybuchy" -> {
                cfg.blast = !arg.equalsIgnoreCase("off");
                BotController.say("Ochrona przed wybuchami: " + (cfg.blast ? "WŁĄCZONA" : "WYŁĄCZONA"));
            }
            case "./ailuk" -> {
                cfg.bow = arg.equalsIgnoreCase("on");
                BotController.say("Łuk i kusza: " + (cfg.bow ? "WŁĄCZONE" : "WYŁĄCZONE (./ailuk on|off)"));
            }
            case "./aipulapki" -> {
                cfg.traps = arg.equalsIgnoreCase("on");
                BotController.say("Pajęczyny i lawa: " + (cfg.traps ? "WŁĄCZONE" : "WYŁĄCZONE (./aipulapki on|off)"));
            }
            case "./aibron" -> {
                switch (arg.toLowerCase(Locale.ROOT)) {
                    case "auto" -> cfg.weapon = BotConfig.Weapon.AUTO;
                    case "mace", "maczuga" -> cfg.weapon = BotConfig.Weapon.MACE;
                    case "spear", "wlocznia", "włócznia" -> cfg.weapon = BotConfig.Weapon.SPEAR;
                    default -> {
                        BotController.say("Użycie: ./aibron <auto|mace|spear>");
                        return;
                    }
                }
                BotController.say("Broń: " + cfg.weapon);
            }
            case "./aipvp" -> bot.pvp(!arg.equalsIgnoreCase("off"));
            case "./aiprogress" -> bot.progress(!arg.equalsIgnoreCase("off"));
            case "./aistats" -> BotController.say(bot.learning.stats());
            case "./aigoal" -> goal(cfg, a);
            default -> BotController.say("Komendy: ./aigui ./aion ./aioff ./aistatus ./aitarget ./aifollow ./aigoal ./aitrust ./aimode ./aiqueue ./aiduel ./aipvp ./aiprogress ./aidebug ./aiauto ./ailuk ./aipulapki ./aiwybuchy ./aibron");
        }
    }

    private static String rest(String[] a) {
        return String.join(" ", java.util.Arrays.copyOfRange(a, 1, a.length));
    }

    private static void goal(BotConfig cfg, String[] a) {
        String kind = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "";
        switch (kind) {
            case "auto" -> cfg.goal = BotConfig.Goal.AUTO;
            case "stoj", "stój", "idle" -> cfg.goal = BotConfig.Goal.IDLE;
            case "eksploruj", "explore" -> cfg.goal = BotConfig.Goal.EXPLORE;
            case "idz", "idź", "goto" -> {
                if (a.length < 5) { BotController.say("Użycie: ./aigoal idz <x> <y> <z>"); return; }
                cfg.gotoPos = new BlockPos(Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4]));
                cfg.goal = BotConfig.Goal.GOTO;
            }
            case "kop", "mine" -> {
                Identifier id = a.length > 2 ? Identifier.tryParse(a[2]) : null;
                if (id == null || !Registries.BLOCK.containsId(id)) {
                    BotController.say("Nieznany blok. Przykład: ./aigoal kop oak_log 10");
                    return;
                }
                cfg.mineId = id.toString();
                cfg.mineRemaining = a.length > 3 ? Integer.parseInt(a[3]) : 16;
                cfg.goal = BotConfig.Goal.MINE;
            }
            default -> {
                BotController.say("Cele: auto | stoj | eksploruj | idz <x y z> | kop <blok> [ile]");
                return;
            }
        }
        BotController.say("Cel: " + cfg.goal);
    }
}
