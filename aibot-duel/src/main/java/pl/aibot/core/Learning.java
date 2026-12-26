package pl.aibot.core;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.entity.player.PlayerEntity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Random;

/**
 * Nauka metodą prób: bot zmienia jedno ustawienie walki, sprawdza je w 3 pojedynkach
 * i zostawia, jeśli wygrał co najmniej tyle razy co najlepszy dotąd zestaw.
 */
public class Learning {
    private static final int TRIAL = 3;
    /** 0: co ile ticków zmienia stronę, 1: dystans walki, 2: przerwa między pajęczynami. */
    private static final double[] MIN = {10, 2.1, 60}, MAX = {45, 2.9, 200}, STEP = {6, 0.15, 20};

    public double[] current = {30, 2.6, 100};
    private double[] best = current.clone();
    private int bestWins, trialWins, trialFights, wins, losses;

    private final Random random = new Random();
    private PlayerEntity opponent;
    private long foughtAt;

    private Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("aibot-learning.properties");
    }

    /** Bot właśnie walczy z tym graczem. */
    public void engaged(PlayerEntity p, long time) {
        opponent = p;
        foughtAt = time;
    }

    private boolean recent(long time) {
        return opponent != null && time - foughtAt >= 0 && time - foughtAt < 200;
    }

    /** Zwraca true, gdy przeciwnik właśnie padł. */
    public boolean checkWin(long time) {
        if (!recent(time) || !(opponent.isDead() || opponent.getHealth() <= 0)) return false;
        result(true);
        return true;
    }

    public void botDied(long time) {
        if (recent(time)) result(false);
    }

    private void result(boolean won) {
        opponent = null;
        BotController.INSTANCE.duels.result(won);
        pl.aibot.behavior.Brain.end(won);
        trialFights++;
        if (won) { wins++; trialWins++; } else losses++;
        if (trialFights >= TRIAL) {
            if (trialWins >= bestWins) { best = current.clone(); bestWins = trialWins; }
            current = best.clone();
            int i = random.nextInt(current.length);
            double change = random.nextBoolean() ? STEP[i] : -STEP[i];
            current[i] = Math.max(MIN[i], Math.min(MAX[i], current[i] + change));
            trialFights = trialWins = 0;
        }
        save();
    }

    public String stats() {
        return "Wygrane: " + wins + " | przegrane: " + losses + " | " + pl.aibot.behavior.Brain.stats();
    }

    public void load() {
        try {
            if (!Files.exists(file())) return;
            Properties p = new Properties();
            try (var in = Files.newInputStream(file())) { p.load(in); }
            for (int i = 0; i < current.length; i++) {
                current[i] = Double.parseDouble(p.getProperty("c" + i, "" + current[i]));
                best[i] = Double.parseDouble(p.getProperty("b" + i, "" + best[i]));
            }
            wins = Integer.parseInt(p.getProperty("wins", "0"));
            losses = Integer.parseInt(p.getProperty("losses", "0"));
            bestWins = Integer.parseInt(p.getProperty("bestWins", "0"));
        } catch (IOException | NumberFormatException e) {
            System.err.println("[aibot] Nie można odczytać nauki: " + e);
        }
    }

    private void save() {
        Properties p = new Properties();
        for (int i = 0; i < current.length; i++) {
            p.setProperty("c" + i, "" + current[i]);
            p.setProperty("b" + i, "" + best[i]);
        }
        p.setProperty("wins", "" + wins);
        p.setProperty("losses", "" + losses);
        p.setProperty("bestWins", "" + bestWins);
        try (var out = Files.newOutputStream(file())) {
            p.store(out, "aibot");
        } catch (IOException e) {
            System.err.println("[aibot] Nie można zapisać nauki: " + e);
        }
    }
}
