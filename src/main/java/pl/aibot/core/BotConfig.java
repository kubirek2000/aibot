package pl.aibot.core;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** Ustawienia. Whitelista jest zapisywana w config/aibot-whitelist.txt. */
public class BotConfig {
    public enum TargetMode { MOBS, PLAYERS, ALL, NONE }
    public enum Goal { IDLE, EXPLORE, GOTO, MINE, AUTO }
    public enum Weapon { AUTO, MACE, SPEAR }

    public TargetMode targetMode = TargetMode.MOBS;
    public String follow;                 // nick śledzonego gracza lub null
    public Goal goal = Goal.AUTO;
    public BlockPos gotoPos;
    public String mineId;                 // np. minecraft:iron_ore
    public int mineRemaining;
    public Weapon weapon = Weapon.AUTO;   // ./aibron: czym walczyć
    public boolean breakObstacles = true; // czy wolno wykopywać przeszkody

    public boolean focus;                 // tylko walka: bez kopania i słupków
    public boolean pvp;                   // ./aipvp: tylko walka z ludźmi
    public boolean progress;              // ./aiprogress: rozwój aż do diamentowego sprzętu
    public boolean bow;                   // ./ailuk: czy wolno strzelać z łuku i kuszy
    public boolean traps;                 // ./aipulapki: pajęczyny i lawa
    public boolean blast = true;          // ./aiwybuchy: ściana i tarcza przed wybuchami
    public boolean debug;                 // ./aidebug: co sekundę stan walki

    private final Set<String> trusted = new TreeSet<>();

    private Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("aibot-whitelist.txt");
    }

    public void load() {
        try {
            if (Files.exists(file())) Files.readAllLines(file()).forEach(l -> {
                if (!l.isBlank()) trusted.add(l.trim().toLowerCase(Locale.ROOT));
            });
        } catch (IOException e) {
            System.err.println("[aibot] Nie można odczytać whitelisty: " + e);
        }
    }

    private void save() {
        try {
            Files.write(file(), trusted);
        } catch (IOException e) {
            System.err.println("[aibot] Nie można zapisać whitelisty: " + e);
        }
    }

    public void trust(String name)   { trusted.add(name.toLowerCase(Locale.ROOT)); save(); }
    public void untrust(String name) { trusted.remove(name.toLowerCase(Locale.ROOT)); save(); }
    public Set<String> trusted()     { return trusted; }

    /** Śledzony gracz też jest zaufany. */
    public boolean isTrusted(String name) {
        return trusted.contains(name.toLowerCase(Locale.ROOT)) || name.equalsIgnoreCase(follow);
    }
}
