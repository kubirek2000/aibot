package pl.aibot.behavior;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import pl.aibot.core.BotController;
import pl.aibot.util.Sensors;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Random;

/**
 * Uczenie przez wzmacnianie (Q-learning). Co pół sekundy walki bot wybiera
 * taktykę i rodzaj ciosu, a potem ocenia wybór: zadane obrażenia na plus,
 * otrzymane na minus, wygrana/przegrana mocno. Wiedza zapisuje się na dysku.
 */
public final class Brain {
    enum Tactic { ATAK, NEUTRAL, KONTRA, KARANIE }

    private static final int ACTIONS = Tactic.values().length * 2; // taktyka x (sprint / kryt)
    private static final int STEP = 10;                 // decyzja co 10 ticków
    private static final double ALPHA = 0.15, GAMMA = 0.9;

    private static final Map<String, double[]> Q = new HashMap<>();
    private static final Random RANDOM = new Random();
    private static boolean loaded;
    private static int decisions;

    private static String state;                        // ostatnia sytuacja
    private static int action;
    private static float lastMine, lastTheirs;
    private static long decidedAt, seenAt;
    private static LivingEntity opponent;

    static boolean crit;

    private Brain() {}

    static Tactic decide(BotController bot, LivingEntity enemy) {
        load();
        long now = bot.world.getTime();
        boolean sameFight = enemy == opponent && now >= seenAt && now - seenAt < 40;
        if (!sameFight) { state = null; opponent = enemy; }
        seenAt = now;
        if (state != null && now - decidedAt < STEP) return current();

        float mine = bot.player.getHealth() + bot.player.getAbsorptionAmount();
        float theirs = enemy.getHealth() + enemy.getAbsorptionAmount();
        double dist = Sensors.reachDistance(bot, enemy);
        String next = (mine - theirs >= 4 ? "lepiej" : theirs - mine >= 4 ? "gorzej" : "rowno")
                + "_" + (dist < 2 ? "blisko" : dist <= 3.2 ? "zasieg" : "daleko")
                + "_" + (busy(enemy) ? "zajety" : enemy.isBlocking() ? "tarcza" : "gotowy")
                + "_" + (mine <= 8 ? "malohp" : "okhp");

        if (state != null) {
            double reward = Math.max(0, lastTheirs - theirs) - Math.max(0, lastMine - mine);
            learn(reward + GAMMA * max(values(next)));
        }

        // Na początku częściej eksperymentuje, z czasem gra to, co działa
        double explore = Math.max(0.05, 0.3 / (1 + decisions / 2000.0));
        double[] v = values(next);
        action = 0;
        if (RANDOM.nextDouble() < explore) action = RANDOM.nextInt(ACTIONS);
        else for (int i = 1; i < ACTIONS; i++) if (v[i] > v[action]) action = i;

        state = next;
        lastMine = mine;
        lastTheirs = theirs;
        decidedAt = now;
        if (++decisions % 100 == 0) save();
        return current();
    }

    /** Koniec walki: duża nagroda lub kara dla ostatniej decyzji. */
    public static void end(boolean won) {
        if (state != null) learn(won ? 20 : -20);
        state = null;
        opponent = null;
        save();
    }

    public static String stats() {
        load();
        return "Poznane sytuacje: " + Q.size() + " | decyzje: " + decisions;
    }

    private static Tactic current() {
        crit = action % 2 == 1;
        return Tactic.values()[action / 2];
    }

    private static void learn(double target) {
        double[] v = values(state);
        v[action] += ALPHA * (target - v[action]);
    }

    /** Nowa sytuacja startuje od rozsądnej podpowiedzi, żeby bot nie był z początku bezradny. */
    private static double[] values(String s) {
        return Q.computeIfAbsent(s, key -> {
            double[] v = new double[ACTIONS];
            Tactic hint = key.contains("zajety") ? Tactic.KARANIE
                    : key.startsWith("lepiej") ? Tactic.ATAK
                    : key.startsWith("gorzej") ? Tactic.KONTRA : Tactic.NEUTRAL;
            v[hint.ordinal() * 2] = 0.5;
            return v;
        });
    }

    private static double max(double[] v) {
        double m = v[0];
        for (double d : v) m = Math.max(m, d);
        return m;
    }

    private static boolean busy(LivingEntity enemy) {
        if (!enemy.isUsingItem()) return false;
        ItemStack s = enemy.getActiveItem();
        return s.contains(DataComponentTypes.FOOD) || s.isOf(Items.POTION)
                || s.isOf(Items.BOW) || s.isOf(Items.CROSSBOW);
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("aibot-brain.properties");
    }

    private static void load() {
        if (loaded) return;
        loaded = true;
        if (!Files.exists(file())) return;
        try (var in = Files.newInputStream(file())) {
            Properties p = new Properties();
            p.load(in);
            decisions = Integer.parseInt(p.getProperty("decisions", "0"));
            for (String key : p.stringPropertyNames()) {
                if (key.equals("decisions")) continue;
                String[] parts = p.getProperty(key).split(",");
                if (parts.length != ACTIONS) continue;
                double[] v = new double[ACTIONS];
                for (int i = 0; i < ACTIONS; i++) v[i] = Double.parseDouble(parts[i]);
                Q.put(key, v);
            }
        } catch (IOException | NumberFormatException e) {
            System.err.println("[aibot] Nie można odczytać mózgu: " + e);
        }
    }

    private static void save() {
        Properties p = new Properties();
        p.setProperty("decisions", "" + decisions);
        Q.forEach((key, v) -> {
            StringBuilder s = new StringBuilder();
            for (double d : v) s.append(s.length() == 0 ? "" : ",").append(d);
            p.setProperty(key, s.toString());
        });
        try (var out = Files.newOutputStream(file())) {
            p.store(out, "aibot brain");
        } catch (IOException e) {
            System.err.println("[aibot] Nie można zapisać mózgu: " + e);
        }
    }
}
