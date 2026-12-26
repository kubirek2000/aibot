package pl.aibot.core;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.world.GameMode;
import pl.aibot.util.Sensors;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * ./aiauto on|off - bot sam włącza walkę w meczu i usypia w lobby.
 * Sygnały: wiadomości serwera, napisy na środku ekranu, ekwipunek i tryb gry.
 */
public class AutoToggle {
    private static final Pattern START = Pattern.compile(
            "match started|duel started|round started|fight!|^go!|walka (się )?rozpocz|pojedynek (się )?rozpocz|runda (się )?rozpocz");
    private static final Pattern END = Pattern.compile(
            "match results|you won|you lost|winner|won the (duel|match|round|game)|victory!|defeat!|wygrał|przegrał|zwycięzc|zwyciężył");
    private static final Pattern START_TITLE = Pattern.compile("(fight|go|walcz|walka|start)!*");
    private static final Pattern END_TITLE = Pattern.compile("victory|defeat|you won|you lost|winner|zwycię|porażka|wygra|przegra");
    /** Linia zwykłego czatu gracza, np. "[VIP] Nick: tekst". */
    private static final Pattern PLAYER_LINE = Pattern.compile("^(?:\\[[^\\]]*\\]\\s*)*(\\w{3,16})\\s*[:»>]");

    private static final int NOBODY_TIMEOUT = 300; // 15 s bez przeciwnika = koniec walki

    private boolean on, fighting, wasLobby;
    private int nobodyTicks, lobbySeenAgo = 1000;

    private boolean oldFocus, oldBreak;
    private BotConfig.TargetMode oldMode;
    private BotConfig.Goal oldGoal;
    private String oldFollow;

    public boolean on() { return on; }

    void set(BotController bot, boolean value) {
        if (value == on) return;
        BotConfig c = bot.config;
        if (value) {
            bot.duels.stop(bot);
            c.pvp = false;
            c.progress = false;
            oldMode = c.targetMode; oldGoal = c.goal; oldFollow = c.follow;
            oldFocus = c.focus; oldBreak = c.breakObstacles;
            bot.enable();
            on = true;
            fighting = false;
            wasLobby = false;
            lobbySeenAgo = 1000;
            c.targetMode = BotConfig.TargetMode.NONE;
            c.goal = BotConfig.Goal.IDLE;
            c.follow = null;
            bot.resetActions();
        } else {
            on = false;
            fighting = false;
            c.targetMode = oldMode; c.goal = oldGoal; c.follow = oldFollow;
            c.focus = oldFocus; c.breakObstacles = oldBreak;
            bot.resetActions();
        }
    }

    /** Wiadomość systemowa z serwera. */
    public void onChat(BotController bot, String raw) {
        if (!on) return;
        String text = raw.replaceAll("§.", "").trim();
        var line = PLAYER_LINE.matcher(text);
        var player = MinecraftClient.getInstance().player;
        // Ktoś tylko napisał np. "you won" na czacie: ignorujemy
        if (player != null && line.find() && player.networkHandler.getPlayerListEntry(line.group(1)) != null) return;
        String lower = text.toLowerCase(Locale.ROOT);
        if (END.matcher(lower).find()) stopFight(bot, "koniec meczu/rundy");
        else if (START.matcher(lower).find()) startFight(bot, "start na czacie");
    }

    /** Duży napis (title/subtitle) na ekranie. */
    public void onTitle(BotController bot, String raw) {
        if (!on) return;
        String lower = raw.replaceAll("§.", "").trim().toLowerCase(Locale.ROOT);
        if (END_TITLE.matcher(lower).find()) stopFight(bot, "napis końca meczu");
        else if (START_TITLE.matcher(lower).matches()) startFight(bot, "napis startu");
    }

    /** Zwraca true, gdy bot ma w tym ticku nic nie robić. */
    boolean tick(BotController bot) {
        if (!on) return false;
        boolean lobby = looksLikeLobby(bot);
        if (lobby) {
            lobbySeenAgo = 0;
            stopFight(bot, "lobby/obserwator");
        } else {
            if (lobbySeenAgo < 1000) lobbySeenAgo++;
            // Przed chwilą było lobby, a teraz mamy zestaw do walki
            if (wasLobby && hasKit(bot)) startFight(bot, "dostałem zestaw");
            // Zestaw bywa dawany chwilę po zniknięciu przedmiotów z lobby
            else if (!fighting && lobbySeenAgo > 1 && lobbySeenAgo < 60 && hasKit(bot)) startFight(bot, "dostałem zestaw");
        }
        wasLobby = lobby;

        if (fighting) {
            if (Sensors.playerNearby(bot, 96)) nobodyTicks = 0;
            else if (++nobodyTicks > NOBODY_TIMEOUT) stopFight(bot, "nikogo w pobliżu");
        }
        return !fighting;
    }

    private void startFight(BotController bot, String reason) {
        if (fighting || bot.player == null || bot.interaction == null || looksLikeLobby(bot)) return;
        fighting = true;
        nobodyTicks = 0;
        bot.config.targetMode = BotConfig.TargetMode.PLAYERS;
        bot.config.focus = true;
        bot.config.breakObstacles = false;
        BotController.say("AUTO: walka włączona (" + reason + ")");
    }

    void stopFight(BotController bot, String reason) {
        if (!fighting) return;
        fighting = false;
        bot.config.targetMode = BotConfig.TargetMode.NONE;
        bot.resetActions(); // tylko raz, żeby nie blokować ręcznego sterowania w lobby
        BotController.say("AUTO: walka wyłączona (" + reason + ")");
    }

    private static boolean looksLikeLobby(BotController bot) {
        GameMode mode = bot.interaction.getCurrentGameMode();
        if (mode == GameMode.SPECTATOR || mode == GameMode.CREATIVE) return true;
        if (mode == GameMode.ADVENTURE && bot.player.getEquippedStack(EquipmentSlot.CHEST).isEmpty()) return true;
        for (int i = 0; i < 9; i++) {
            ItemStack s = bot.player.getInventory().getStack(i);
            if (s.isOf(Items.COMPASS) || s.isOf(Items.NETHER_STAR) || s.isOf(Items.CLOCK)) return true;
        }
        return false;
    }

    private static boolean hasKit(BotController bot) {
        if (bot.player.getEquippedStack(EquipmentSlot.CHEST).isEmpty()) return false;
        for (int i = 0; i < 9; i++) {
            ItemStack s = bot.player.getInventory().getStack(i);
            if (s.isIn(ItemTags.SWORDS) || s.isIn(ItemTags.AXES)) return true;
        }
        return false;
    }
}
