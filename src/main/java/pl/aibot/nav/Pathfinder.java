package pl.aibot.nav;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;

import java.util.*;

/** Lokalne A*: chodzenie, skok o 1, zejście do 3 bloków, pływanie. */
public final class Pathfinder {
    private static final int MAX_NODES = 2500;

    private Pathfinder() {}

    private record Node(BlockPos pos, Node parent, double cost, double score) {}

    /** Zwraca drogę do celu (w promieniu range) albo do punktu najbliżej celu. */
    public static List<BlockPos> find(World w, BlockPos start, BlockPos goal, double range) {
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        Map<BlockPos, Double> best = new HashMap<>();
        Node closest = new Node(start, null, 0, dist(start, goal));
        open.add(closest);
        best.put(start, 0.0);
        int visited = 0;

        while (!open.isEmpty() && visited++ < MAX_NODES) {
            Node n = open.poll();
            if (dist(n.pos, goal) < dist(closest.pos, goal)) closest = n;
            if (dist(n.pos, goal) <= range) { closest = n; break; }

            for (BlockPos next : neighbors(w, n.pos)) {
                double cost = n.cost + dist(n.pos, next) + (Terrain.isWater(w, next) ? 2 : 0);
                if (cost >= best.getOrDefault(next, Double.MAX_VALUE)) continue;
                best.put(next, cost);
                open.add(new Node(next, n, cost, cost + dist(next, goal)));
            }
        }
        LinkedList<BlockPos> path = new LinkedList<>();
        for (Node n = closest; n.parent != null; n = n.parent) path.addFirst(n.pos);
        return new ArrayList<>(path);
    }

    private static double dist(BlockPos a, BlockPos b) {
        return Math.sqrt(a.getSquaredDistance(b));
    }

    private static List<BlockPos> neighbors(World w, BlockPos p) {
        List<BlockPos> out = new ArrayList<>(12);
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos side = p.offset(d);
            if (Terrain.standable(w, side)) {
                out.add(side);
            } else if (Terrain.passable(w, p.up(2)) && Terrain.standable(w, side.up())) {
                out.add(side.up()); // skok
            } else if (Terrain.passable(w, side) && Terrain.passable(w, side.up())) {
                for (int drop = 1; drop <= 3; drop++) {
                    BlockPos low = side.down(drop);
                    if (Terrain.standable(w, low)) { out.add(low); break; }
                    if (!Terrain.passable(w, low)) break;
                }
            }
            // Po skosie tylko po płaskim i bez ścinania rogów
            Direction d2 = d.rotateYClockwise();
            BlockPos diag = side.offset(d2);
            if (Terrain.standable(w, diag) && Terrain.standable(w, side) && Terrain.standable(w, p.offset(d2))) {
                out.add(diag);
            }
        }
        if (Terrain.isWater(w, p)) {
            if (Terrain.standable(w, p.up())) out.add(p.up());
            if (Terrain.isWater(w, p.down()) && Terrain.passable(w, p.down())) out.add(p.down());
        }
        return out;
    }
}
