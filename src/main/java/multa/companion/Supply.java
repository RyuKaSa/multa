package multa.companion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;

/**
 * Fetches from the known chests what the next step of an endless list works with, so that the order of the steps and their exact words do not matter:
 * what an earlier step has put away is there again when it is to be crafted or sold.
 */
final class Supply {
    /** So much of a kind at once: enough for a villager to be sold out, and it leaves room in the bag. */
    static final int LOT = 384;
    private static final int REACH = 64;

    private Supply() {}

    private static String arg(Works.Step s, String key) {
        return Tools.text(s.args(), key, "").toLowerCase(java.util.Locale.ROOT).trim();
    }

    /** Sold for emeralds, not bought. */
    static boolean sells(Works.Step s) {
        return s.tool().equals("trade") && arg(s, "item").matches("(minecraft:)?emeralds?");
    }

    /** Fills in what was left open: a sale without a price sells what the list has crafted or harvested before it, and as often as possible. */
    static void complete(List<Works.Step> steps) {
        for (int i = 0; i < steps.size(); i++) {
            Works.Step s = steps.get(i);
            if (!sells(s)) {
                continue;
            }
            for (int k = i - 1; k >= 0 && arg(s, "pay").isEmpty(); k--) {
                Works.Step b = steps.get(k);
                String made = b.tool().equals("craft") || b.tool().equals("smelt") ? arg(b, "item") : b.tool().equals("farm") ? arg(b, "crop") : "";
                if (Recipes.exists(made)) {
                    s.args().addProperty("pay", made);
                }
            }
            if (!arg(s, "pay").isEmpty() && !s.args().has("times")) {
                s.args().addProperty("times", 0);
            }
        }
    }

    /** What has to be fetched before this step, or null. */
    static Job of(List<Works.Step> steps, int turn, BlockPos spot) {
        Works.Step s = steps.get(turn);
        Map<String, Integer> there = new HashMap<>();
        for (var c : Chests.with(i -> true)) {
            if (c.getKey().closerThan(spot, REACH) && Chests.seen(c.getKey()) != null) {
                Chests.seen(c.getKey()).items.forEach((i, n) -> there.merge(i, n, Integer::sum));
            }
        }
        Map<String, Integer> want = new LinkedHashMap<>(); // how many it wants to have in the bag
        if (s.tool().equals("craft")) {
            String item = Tools.item(s.args());
            int count = Tools.number(s.args(), "count", 1, 0, 2000);
            if (count > 0) {
                if (!Works.enough(item, count) && Acts.have(item) < LOT) { // nor does it fill its bag round by round
                    Map<String, Integer> all = new HashMap<>(Works.bag());
                    there.forEach((i, n) -> all.merge(i, n, Integer::sum));
                    needs(item, count, all, 3, want);
                }
            } else if (Acts.have(item) < LOT) {
                Set<String> parts = new HashSet<>();
                parts(item, 3, parts);
                for (String p : parts) {
                    int most = handled(steps, p);
                    if (most > 0 && there.getOrDefault(p, 0) > 0) {
                        want.put(p, Math.min(most, LOT - Acts.have(item)));
                    }
                }
            }
        } else if (sells(s) && !arg(s, "pay").isEmpty()) {
            for (String i : Market.costs("emerald", arg(s, "pay"))) {
                int times = Tools.number(s.args(), "times", 1, 0, 1000);
                want.put(i, times == 0 ? LOT : Math.min(LOT, times * 64));
            }
        }
        List<Works.Get> gets = new ArrayList<>();
        int free = Acts.freeSlots() - 4;
        for (var e : want.entrySet()) {
            int have = Acts.have(e.getKey()), size = Math.max(1, Recipes.stack(e.getKey()).getMaxStackSize());
            int more = Math.min(Math.min(e.getValue() - have, there.getOrDefault(e.getKey(), 0)), free * size);
            if (more > 0) {
                free -= (more + size - 1) / size;
                Works.Get g = new Works.Get(e.getKey(), have + more, Set.of());
                g.stored = true;
                gets.add(g);
            }
        }
        return gets.isEmpty() ? null : new Job.Script() {
            private int at;

            @Override
            Job next() {
                return at == gets.size() ? done("ok") : gets.get(at++); // what is not there any more is missing in the step itself, which says so
            }

            @Override
            public String progress() {
                return "fetching " + String.join(", ", want.keySet()) + " from the chests";
            }
        };
    }

    /** How much of this the list may use up: only what it harvests, digs, fetches or puts away itself. Other things in the chests are not its business. */
    private static int handled(List<Works.Step> steps, String item) {
        int most = 0;
        for (Works.Step s : steps) {
            String what = switch (s.tool()) {
                case "farm" -> arg(s, "crop");
                case "mine" -> arg(s, "name");
                case "put", "take", "get", "pick_up", "craft", "smelt" -> arg(s, "item");
                default -> "";
            };
            if (what.isEmpty() || what.equals("all") || !Things.items(what).test(Recipes.stack(item))) {
                continue;
            }
            int n = Tools.number(s.args(), "count", 0, 0, 99999);
            if (s.tool().equals("mine") && n > 0) {
                return Math.min(n, LOT); // what it digs in a round is what it may use in a round
            }
            most = LOT;
        }
        return most;
    }

    private static void parts(String item, int depth, Set<String> out) {
        for (Recipes.Way w : Recipes.ways(item)) {
            if (!w.furnace()) {
                for (List<String> options : w.parts()) {
                    for (String o : options) {
                        if (out.add(o) && depth > 1) {
                            parts(o, depth - 1, out);
                        }
                    }
                }
            }
        }
    }

    private static void needs(String item, int count, Map<String, Integer> all, int depth, Map<String, Integer> want) {
        Recipes.Way w = Recipes.best(item, false, all);
        if (w == null || depth == 0) {
            return;
        }
        Recipes.needs(w, count, all).forEach((i, n) -> {
            int stocked = Math.min(n, all.getOrDefault(i, 0));
            if (stocked > 0) {
                want.merge(i, stocked, Integer::sum);
            }
            if (stocked < n) {
                needs(i, n - stocked, all, depth - 1, want);
            }
        });
    }
}
