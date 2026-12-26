package pl.aibot.core;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;
import pl.aibot.util.Sensors;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kolejki (./aiqueue) i pojedynki (./aiduel).
 * Poza meczem bot stoi i nikogo nie atakuje; tryb walki z graczami włącza się dopiero w meczu.
 */
public class Duels {
    private enum Phase { OFF, ACCEPTING, JOINING, WAITING, MATCH, COOLDOWN }

    // Czasy w tickach (20 = 1 s)
    private static final int CLICK_DELAY = 10, GUI_TIMEOUT = 100, ACCEPT_DELAY = 30, ACCEPT_TIMEOUT = 1200,
            NO_CONTACT = 600, LOST_OPPONENT = 300, AFTER_KILL = 50, COOLDOWN = 120;

    /** Jedyne komendy z klikalnych wiadomości, jakie bot wolno uruchomić. */
    private static final Pattern ACCEPT_COMMAND = Pattern.compile(
            "/?((duel|duels|1v1|pvp) accept( [\\w-]+)*|accept( [\\w-]+)?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DUEL_WORDS = Pattern.compile("duel|pojedyn|challeng|wyzyw|wyzwa|1v1");
    private static final List<Pattern> REQUESTS = List.of(
            request("(\\w{3,16}) (?:has )?sent you a (?:\\w+ )?duel"),
            request("duel request from:? (\\w{3,16})"),
            request("(\\w{3,16}) (?:has )?(?:challenged you|wants to duel)"),
            request("(\\w{3,16}) (?:wyzywa|wyzwał\\w*) (?:cię|cie)"),
            request("(\\w{3,16}) (?:zaprasza|zaprosił\\w*) (?:cię|cie) (?:do|na) (?:pojedyn|duel)"));
    private static final Pattern MATCH_START = Pattern.compile(
            "match started|duel started|fight!|walka rozpoczęta|pojedynek (się )?rozpoczął");
    private static final Pattern MATCH_END = Pattern.compile(
            "match results|you won|you lost|wygrałeś|przegrałeś|victory!|defeat!|winner:");

    private static final Pattern UNKNOWN_COMMAND = Pattern.compile(
            "unknown command|unknown or incomplete command|nieznana (lub niepełna )?komenda|nie ma takiej komendy");

    private static Pattern request(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    // Ustawienia zapisywane w config/aibot-queue.properties
    private String queueCommand = "/queue";
    private String choice = "";          // np. "Unranked > Sword"
    private String acceptCommand = "/duel accept {nick}";
    private boolean autoAccept = true;

    private Phase phase = Phase.OFF;

    /** Tryby do przycisków, klawiszy i samodzielnego wyboru. */
    static final String[] MODES = {"Sword", "Axe", "UHC", "NoDebuff", "SMP"};
    private boolean autoMode;            // true: bot sam wybiera tryb przed każdą kolejką
    private final java.util.Map<String, int[]> modeStats = new java.util.HashMap<>(); // {mecze, wygrane}
    private final java.util.Set<String> missingModes = new java.util.HashSet<>();   // nie ma ich w menu
    private final java.util.Random random = new java.util.Random();
    private boolean looping;             // true: po meczu wchodzimy do kolejki od nowa
    private long now, since;             // własny licznik ticków; kiedy zaczęła się faza
    private String pendingCommand;       // komenda akceptująca, czeka na wysłanie
    private List<String> steps = List.of();
    private int step;
    private boolean itemUsed;            // tryb miecza: czy już kliknęliśmy przedmiot
    private boolean swordFallback;       // serwer nie zna komendy, więc klikamy miecz
    private long stepAt, mentionedAt = -100;

    private PlayerEntity opponent;
    private long seenAt, killedAt;
    private boolean fought;
    private Object lastWorld;
    private Vec3d lastPos;
    private boolean respawnSent;
    private long ignoreMoveUntil;        // po rzuceniu perły teleport jest nasz

    public void expectTeleport() { ignoreMoveUntil = now + 100; }
    private boolean roaming;             // po zabójstwie: chodzimy, nikogo nie atakując

    void roam() { roaming = true; }

    private void stopRoaming(BotController bot) {
        if (!roaming) return;
        roaming = false;
        bot.config.goal = BotConfig.Goal.IDLE;
        bot.resetActions();
    }

    // Ustawienia bota sprzed sesji
    private boolean saved, oldFocus, oldBreak;
    private BotConfig.TargetMode oldMode;
    private BotConfig.Goal oldGoal;
    private String oldFollow;

    public boolean active()  { return phase != Phase.OFF; }
    public boolean inMatch() { return phase == Phase.MATCH; }
    public String status()   { return phase.name() + (looping ? " (kolejka w pętli)" : ""); }

    // ---------- dla GUI ----------

    String acceptCommand() { return acceptCommand; }
    boolean autoAccept()   { return autoAccept; }

    /** Wejście na tryb przez kliknięcie miecza. "auto" = bot wybiera sam. */
    void joinMode(BotController bot, String mode) {
        if (MinecraftClient.getInstance().player == null) return;
        if (mode.isBlank()) {
            BotController.say("Użycie: ./aimode <" + String.join("|", MODES) + "|auto|off>");
            return;
        }
        if (mode.equalsIgnoreCase("off")) { queueCommandLine(bot, "off"); return; }
        if (inMatch()) { BotController.say("Trwa mecz, tryb zmienisz po nim"); return; }
        if (active()) stop(bot);
        boolean auto = mode.equalsIgnoreCase("auto");
        useQueue("@miecz", auto ? "" : mode);
        autoMode = auto;
        missingModes.clear();
        queueCommandLine(bot, "");
    }

    /** Najpierw próbuje każdego trybu, potem zwykle wybiera ten z najlepszym procentem wygranych. */
    private String pickMode() {
        List<String> open = new ArrayList<>();
        for (String m : MODES) if (!missingModes.contains(m)) open.add(m);
        if (open.isEmpty()) return "";
        for (String m : open) if (!modeStats.containsKey(m)) return m;
        if (random.nextDouble() < 0.25) return open.get(random.nextInt(open.size()));
        String best = open.get(0);
        for (String m : open) if (score(m) > score(best)) best = m;
        return best;
    }

    private double score(String mode) {
        int[] s = modeStats.get(mode);
        return (s[1] + 1.0) / (s[0] + 2.0);
    }

    void result(boolean won) {
        int[] s = modeStats.get(choice);
        if (phase == Phase.OFF || s == null || !won) return;
        s[1]++;
        save();
    }

    void useQueue(String command, String path) {
        autoMode = false;
        queueCommand = command;
        choice = path;
        save();
    }

    void setAcceptCommand(String value) { acceptCommand = value.trim(); }
    void setAutoAccept(boolean value)   { autoAccept = value; }

    // ---------- komendy ----------

    void queueCommandLine(BotController bot, String rest) {
        if (rest.equalsIgnoreCase("off")) {
            stop(bot);
            BotController.say("Kolejka wyłączona");
            return;
        }
        if (rest.toLowerCase(Locale.ROOT).startsWith("cmd ")) {
            queueCommand = rest.substring(4).trim();
            save();
            BotController.say("Komenda kolejki: " + queueCommand);
            return;
        }
        if (rest.equalsIgnoreCase("clear")) { choice = ""; save(); BotController.say("Wybór w menu wyczyszczony"); return; }
        String[] words = rest.split(" ", 2);
        if (words[0].equalsIgnoreCase("miecz")) {
            queueCommand = "@miecz";
            rest = words.length > 1 ? words[1].trim() : "";
            save();
        } else if (words[0].equalsIgnoreCase("slot")) {
            String[] args = words.length > 1 ? words[1].trim().split(" ", 2) : new String[0];
            if (args.length == 0 || !args[0].matches("[1-9]")) {
                BotController.say("Użycie: ./aiqueue slot <1-9> [nazwa w menu]");
                return;
            }
            queueCommand = "@slot" + args[0];
            rest = args.length > 1 ? args[1].trim() : "";
            save();
        }
        if (!rest.isEmpty()) { choice = rest; autoMode = false; save(); }
        if (MinecraftClient.getInstance().player == null) return;
        bot.enable();
        begin(bot);
        looping = true;
        swordFallback = false;
        lastWorld = null;
        join(bot);
    }

    void duelCommandLine(BotController bot, String rest) {
        if (rest.equalsIgnoreCase("on") || rest.equalsIgnoreCase("off")) {
            autoAccept = rest.equalsIgnoreCase("on");
            save();
        } else if (rest.toLowerCase(Locale.ROOT).startsWith("cmd ")) {
            acceptCommand = rest.substring(4).trim();
            save();
        }
        BotController.say("Akceptowanie dueli: " + (autoAccept ? "włączone" : "wyłączone")
                + " | komenda: " + acceptCommand + "  (./aiduel on|off|cmd <komenda z {nick}>)");
    }

    // ---------- czat ----------

    /** Wiadomość systemowa z serwera. */
    public void onMessage(BotController bot, Text message) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!bot.isEnabled() || mc.player == null) return;
        String text = message.getString().replaceAll("§.", "");
        String lower = text.toLowerCase(Locale.ROOT);

        if (phase == Phase.JOINING && !queueCommand.startsWith("@") && !swordFallback
                && UNKNOWN_COMMAND.matcher(lower).find()) {
            swordFallback = true;
            BotController.say("Serwer nie ma tej komendy, klikam miecz");
            join(bot);
            return;
        }
        if (phase == Phase.MATCH && fought && MATCH_END.matcher(lower).find()) { endMatch(bot); return; }
        if ((phase == Phase.WAITING || phase == Phase.ACCEPTING) && MATCH_START.matcher(lower).find()) {
            startMatch(bot);
            return;
        }

        if (DUEL_WORDS.matcher(lower).find()) mentionedAt = now;
        if (!autoAccept || phase == Phase.MATCH || phase == Phase.ACCEPTING) return;
        if (now - mentionedAt > 40) return; // przycisk "akceptuj" bywa w osobnej linii

        String command = clickCommand(message);
        if (command == null) {
            for (Pattern p : REQUESTS) {
                Matcher m = p.matcher(text);
                if (m.find() && mc.player.networkHandler.getPlayerListEntry(m.group(1)) != null) {
                    command = acceptCommand.replace("{nick}", m.group(1));
                    break;
                }
            }
        }
        if (command == null) return;
        if (phase == Phase.OFF) { begin(bot); looping = false; }
        pendingCommand = command;
        set(Phase.ACCEPTING);
        bot.resetActions();
        BotController.say("Zaproszenie na duel, akceptuję: " + command);
    }

    private static String clickCommand(Text message) {
        String[] found = {null};
        message.visit((style, part) -> {
            if (style.getClickEvent() instanceof ClickEvent.RunCommand run
                    && ACCEPT_COMMAND.matcher(run.command().trim()).matches()) found[0] = run.command().trim();
            return Optional.empty();
        }, Style.EMPTY);
        return found[0];
    }

    // ---------- co tick ----------

    /** Zwraca true, gdy zwykłe zachowania bota mają w tym ticku nic nie robić. */
    boolean tick(BotController bot) {
        now++;
        if (phase == Phase.OFF) return false;
        respawnSent = false;

        Vec3d pos = bot.player.getEntityPos();
        boolean moved = lastWorld != null && (lastWorld != bot.world
                || (now > ignoreMoveUntil && lastPos.squaredDistanceTo(pos) > 400));
        lastWorld = bot.world;
        lastPos = pos;
        boolean attacked = bot.player.hurtTime > 0 && bot.player.getAttacker() instanceof PlayerEntity;

        switch (phase) {
            case ACCEPTING -> {
                if (pendingCommand != null) {
                    if (now - since >= ACCEPT_DELAY) {
                        send(bot, pendingCommand);
                        pendingCommand = null;
                        since = now;
                    }
                } else if (moved || attacked) startMatch(bot);
                else if (now - since > ACCEPT_TIMEOUT) backToIdle(bot);
            }
            case JOINING -> clickMenu(bot);
            case WAITING -> {
                if (moved || attacked) startMatch(bot);
            }
            case MATCH -> {
                if (bot.player.isSpectator()) { endMatch(bot); return true; }
                watchMatch(bot, moved);
                return phase != Phase.MATCH;
            }
            case COOLDOWN -> {
                if (moved) stopRoaming(bot); // wróciliśmy do lobby
                if (attacked) startMatch(bot); // kolejna runda
                else if (now - since > COOLDOWN) backToIdle(bot);
            }
            default -> {}
        }
        if (phase == Phase.COOLDOWN && roaming) return false; // chodzimy po arenie
        return phase != Phase.MATCH && phase != Phase.OFF;
    }

    private void watchMatch(BotController bot, boolean moved) {
        if (moved && fought) { stopRoaming(bot); endMatch(bot); return; }
        if (bot.sensors.target instanceof PlayerEntity p) {
            opponent = p;
            seenAt = now;
            fought = true;
        }
        if (opponent != null && (opponent.isDead() || opponent.getHealth() <= 0)) {
            if (killedAt == 0) killedAt = now; // chwila na zapisanie wygranej
            if (now - killedAt > AFTER_KILL) {
                if (!roaming && Sensors.playerNearby(bot, 30)) { // ktoś jeszcze jest: walczymy dalej
                    opponent = null;
                    killedAt = 0;
                    seenAt = now;
                } else endMatch(bot);
            }
            return;
        }
        if (fought && now - seenAt > LOST_OPPONENT) endMatch(bot);
        else if (!fought && now - since > NO_CONTACT) {
            // Fałszywy start (np. zwykła teleportacja): czekamy dalej, bez ponownego /queue
            bot.resetActions();
            bot.config.targetMode = BotConfig.TargetMode.NONE;
            set(Phase.WAITING);
        }
    }

    /** Śmierć w trakcie sesji: odradzamy się zamiast wyłączać bota. */
    void botDied(BotController bot) {
        if (respawnSent) return;
        respawnSent = true;
        bot.learning.botDied(bot.world.getTime());
        endMatch(bot);
        bot.player.requestRespawn();
    }

    // ---------- fazy ----------

    private void begin(BotController bot) {
        BotConfig c = bot.config;
        if (!saved) {
            saved = true;
            oldMode = c.targetMode; oldGoal = c.goal; oldFollow = c.follow;
            oldFocus = c.focus; oldBreak = c.breakObstacles;
        }
        c.targetMode = BotConfig.TargetMode.NONE;
        c.goal = BotConfig.Goal.IDLE;
        c.follow = null;
        c.focus = true;
        c.breakObstacles = false;
        lastWorld = null;
    }

    private void set(Phase next) {
        phase = next;
        since = now;
    }

    private void join(BotController bot) {
        stopRoaming(bot);
        if (autoMode) {
            choice = pickMode();
            BotController.say("Wybieram tryb: " + choice);
        }
        List<String> list = new ArrayList<>();
        for (String s : choice.split(">")) if (!s.isBlank()) list.add(s.trim());
        steps = list;
        step = 0;
        stepAt = now;
        bot.resetActions();
        set(Phase.JOINING);
        itemUsed = false;
        if (!usesItem()) send(bot, queueCommand);
    }

    private boolean usesItem() {
        return swordFallback || queueCommand.startsWith("@");
    }

    /** Bierze miecz (albo wskazany slot) z paska i klika nim prawym przyciskiem. */
    private void useQueueItem(BotController bot) {
        if (now - since < CLICK_DELAY) return;
        boolean bySlot = !swordFallback && queueCommand.startsWith("@slot");
        for (int i = 0; i < 9; i++) {
            ItemStack stack = bot.player.getInventory().getStack(i);
            boolean wanted = bySlot ? i == queueCommand.charAt(5) - '1' : stack.isIn(ItemTags.SWORDS);
            if (!wanted || stack.isEmpty()) continue;
            bot.player.getInventory().setSelectedSlot(i);
            bot.interaction.interactItem(bot.player, Hand.MAIN_HAND);
            itemUsed = true; // tylko raz: drugie kliknięcie często wypisuje z kolejki
            since = stepAt = now;
            return;
        }
        // Po powrocie do lobby przedmioty potrafią pojawić się z opóźnieniem
        if (now - since > GUI_TIMEOUT) {
            stop(bot);
            BotController.say("Nie mam czym kliknąć: brak " + (bySlot ? "przedmiotu w tym slocie" : "miecza na pasku"));
        }
    }

    /** Klika kolejne pozycje w menu kolejki (skrzynce), jeśli serwer je otworzy. */
    private void clickMenu(BotController bot) {
        if (usesItem() && !itemUsed) { useQueueItem(bot); return; }
        ScreenHandler handler = bot.player.currentScreenHandler;
        boolean menu = bot.mc.currentScreen instanceof HandledScreen<?> && handler != bot.player.playerScreenHandler;
        if (!menu) {
            // Menu zamknięte po kliknięciach albo serwer w ogóle go nie używa
            if ((step > 0 && step >= steps.size() && now - stepAt > CLICK_DELAY) || now - since > GUI_TIMEOUT) {
                set(Phase.WAITING);
                BotController.say("Czekam w kolejce");
            }
            return;
        }
        if (now - stepAt < CLICK_DELAY) return;
        if (step < steps.size()) {
            String wanted = steps.get(step).toLowerCase(Locale.ROOT);
            for (Slot slot : handler.slots) {
                if (slot.inventory == bot.player.getInventory() || !slot.hasStack()) continue;
                if (!slot.getStack().getName().getString().toLowerCase(Locale.ROOT).contains(wanted)) continue;
                bot.interaction.clickSlot(handler.syncId, slot.id, 0, SlotActionType.PICKUP, bot.player);
                step++;
                stepAt = now;
                return;
            }
            if (now - since < GUI_TIMEOUT) return; // zawartość menu może jeszcze się ładować
        } else if (!steps.isEmpty()) {
            bot.player.closeHandledScreen(); // serwer sam nie zamknął menu
            set(Phase.WAITING);
            BotController.say("Czekam w kolejce");
            return;
        } else if (now - stepAt < 30) {
            return;
        }
        List<String> names = new ArrayList<>();
        for (Slot slot : handler.slots) {
            if (slot.inventory != bot.player.getInventory() && slot.hasStack()) {
                String name = slot.getStack().getName().getString().trim();
                if (!name.isEmpty() && !names.contains(name)) names.add(name);
            }
        }
        bot.player.closeHandledScreen();
        if (autoMode) { // tego trybu nie ma na serwerze: próbujemy następnego
            missingModes.add(choice);
            if (missingModes.size() < MODES.length) { join(bot); return; }
        }
        stop(bot);
        BotController.say("Nie wiem, co kliknąć. W menu jest: " + String.join(", ", names));
        BotController.say("Wpisz np. ./aiqueue <nazwa> albo ./aiqueue <nazwa> > <druga nazwa>");
    }

    private void startMatch(BotController bot) {
        opponent = null;
        fought = false;
        killedAt = 0;
        pendingCommand = null;
        stopRoaming(bot);
        bot.resetActions();
        bot.config.targetMode = BotConfig.TargetMode.PLAYERS;
        if (!choice.isEmpty()) modeStats.computeIfAbsent(choice, k -> new int[2])[0]++;
        set(Phase.MATCH);
        BotController.say("Mecz się zaczął");
    }

    private void endMatch(BotController bot) {
        if (!roaming) bot.resetActions();
        bot.config.targetMode = BotConfig.TargetMode.NONE;
        set(Phase.COOLDOWN);
    }

    private void backToIdle(BotController bot) {
        if (looping) { join(bot); return; }
        if (roaming) { oldMode = BotConfig.TargetMode.NONE; oldGoal = BotConfig.Goal.EXPLORE; }
        stop(bot);
    }

    /** Koniec sesji: przywraca poprzednie ustawienia. */
    void stop(BotController bot) {
        phase = Phase.OFF;
        looping = false;
        autoMode = false;
        pendingCommand = null;
        opponent = null;
        roaming = false;
        if (!saved) return;
        saved = false;
        BotConfig c = bot.config;
        c.targetMode = oldMode; c.goal = oldGoal; c.follow = oldFollow;
        c.focus = oldFocus; c.breakObstacles = oldBreak;
        bot.resetActions();
    }

    private static void send(BotController bot, String command) {
        // Gracz z klienta, bo bot.player jest ustawiany dopiero w pierwszym ticku po włączeniu
        var network = MinecraftClient.getInstance().player.networkHandler;
        // "/x" to komenda serwera; wszystko inne (np. "./queue") idzie jako zwykła wiadomość
        if (command.startsWith("/")) network.sendChatCommand(command.substring(1));
        else if (ACCEPT_COMMAND.matcher(command).matches()) network.sendChatCommand(command);
        else network.sendChatMessage(command);
    }

    // ---------- zapis ----------

    private Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("aibot-queue.properties");
    }

    public void load() {
        if (!Files.exists(file())) return;
        Properties p = new Properties();
        try (var in = Files.newBufferedReader(file())) {
            p.load(in);
        } catch (IOException e) {
            System.err.println("[aibot] Nie można odczytać ustawień kolejki: " + e);
        }
        queueCommand = p.getProperty("queue", queueCommand);
        choice = p.getProperty("choice", choice);
        acceptCommand = p.getProperty("accept", acceptCommand);
        autoAccept = Boolean.parseBoolean(p.getProperty("autoAccept", "" + autoAccept));
        for (String key : p.stringPropertyNames()) {
            if (!key.startsWith("mode.")) continue;
            String[] v = p.getProperty(key).split(",");
            modeStats.put(key.substring(5), new int[]{Integer.parseInt(v[0]), Integer.parseInt(v[1])});
        }
    }

    void save() {
        Properties p = new Properties();
        p.setProperty("queue", queueCommand);
        p.setProperty("choice", choice);
        p.setProperty("accept", acceptCommand);
        p.setProperty("autoAccept", "" + autoAccept);
        modeStats.forEach((m, s) -> p.setProperty("mode." + m, s[0] + "," + s[1]));
        try (var out = Files.newBufferedWriter(file())) {
            p.store(out, "aibot");
        } catch (IOException e) {
            System.err.println("[aibot] Nie można zapisać ustawień kolejki: " + e);
        }
        // GUI ma własny plik: bez tego po restarcie nadpisałby zmiany z komend czatu
        new AiBotGui().getConfig().save();
    }
}
