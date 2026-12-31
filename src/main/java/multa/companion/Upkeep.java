package multa.companion;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;

/**
 * Keeps itself going during work without an end: food, worn tools and armour, tools that are gone.
 * It takes only from chests, repairs at an anvil, and makes simple tools from what is stored; when that is not possible it says so.
 */
final class Upkeep {
    /** How far from its place it goes for that. */
    private static final int REACH = 64;
    private static final int LITTLE = 6, MEALS = 24;
    private static final String KINDS = "pickaxe|axe|shovel|hoe|sword|fishing_rod|shears|bow|crossbow";

    private final BlockPos spot;
    /** Kinds of tools it works with: what it had at the start, and what the job needs. */
    private final Set<String> kit = new TreeSet<>();
    /** Needs that could not be met, and when it tries again. */
    private final Map<String, Long> later = new HashMap<>();
    private final Map<String, Long> hush = new HashMap<>();
    private String need = "", trouble = "";
    private long looked = -99999, dressed = -99999;

    Upkeep(BlockPos spot, List<String> tools, boolean guards) {
        this.spot = spot;
        sleeps = !tools.contains("guard");
        for (int i = 0; i < 36; i++) {
            String k = kind(Acts.me().getInventory().getItem(i));
            if (!k.isEmpty()) {
                kit.add(k);
            }
        }
        if (tools.contains("fish")) {
            kit.add("fishing_rod");
        }
        if (tools.contains("mine")) {
            kit.add("pickaxe");
        }
        if (guards || tools.contains("attack")) {
            kit.add("sword");
        }
    }

    private boolean quiet;
    /** Whoever guards stays awake. */
    private final boolean sleeps;

    /** By day it sees to a bed for the night: from a chest, made from what is stored, else with wool from far away. */
    private Job bed() {
        long now = Acts.level().getGameTime();
        if (Settings.now.level > 2 || now < Multa.cur.bedded || Mine.Work.night() || !Guard.dimension(Acts.level()).equals("minecraft:overworld")
                || Acts.have(s -> Things.id(s).endsWith("_bed")) > 0 || Night.bed() != null) {
            return null;
        }
        Multa.cur.bedded = now + 6000;
        Map<String, Integer> there = stock(false), all = stock(true);
        String has = there.keySet().stream().filter(i -> i.endsWith("_bed")).findFirst().orElse(null);
        if (has != null) {
            return starts("a bed", stored(has, 1));
        }
        String of = Survival.wool(all);
        if (of != null || covers("white_bed", 1, all, 3)) {
            return starts("a bed", new Works.Get(of != null ? of : "white_bed", 1, Set.of())); // the wood for it may still stand in the forest
        }
        if (Works.bare() || Acts.level().getOverworldClockTime() % 24000 > 4000 || meals() < 4 || Acts.me().getHealth() < 16) {
            return null; // first something to wear, then far away for wool
        }
        Multa.cur.bedded = now + 24000; // one search a day
        return starts("wool for a bed", Survival.sheep(spot));
    }

    /** Troubles only go into the log: nobody is there to help. */
    Upkeep quiet() {
        quiet = true;
        return this;
    }

    private static String kind(ItemStack s) {
        String id = Things.id(s), k = id.substring(id.lastIndexOf('_') + 1);
        return id.equals("fishing_rod") ? id : k.matches(KINDS) ? k : "";
    }

    private static int left(ItemStack s) {
        return s.isDamageableItem() ? s.getMaxDamage() - s.getDamageValue() : 99999;
    }

    /** Worn so far that it should be seen to. */
    static boolean low(ItemStack s) {
        return s.isDamageableItem() && left(s) <= Math.max(12, s.getMaxDamage() / 10);
    }

    private static boolean meal(String id) {
        if (!Recipes.exists(id) || Survival.COOKED.containsKey(id)) { // raw: that is cooked first
            return false;
        }
        ItemStack s = Recipes.stack(id);
        return s.get(DataComponents.FOOD) != null && !id.matches(Works.BAD_FOOD) && s.get(DataComponents.FOOD).nutrition() >= 3;
    }

    static int meals() {
        return Works.bag().entrySet().stream().filter(e -> meal(e.getKey())).mapToInt(Map.Entry::getValue).sum();
    }

    /** What lies in the known chests around its place, together with its own bag. */
    private Map<String, Integer> stock(boolean bag) {
        Map<String, Integer> all = bag ? new HashMap<>(Works.bag()) : new HashMap<>();
        for (var c : Chests.with(i -> true)) {
            if (c.getKey().closerThan(spot, REACH) && Chests.seen(c.getKey()) != null) {
                Chests.seen(c.getKey()).items.forEach((i, n) -> all.merge(i, n, Integer::sum));
            }
        }
        return all;
    }

    /** Can it be made from the stock alone? */
    private static boolean covers(String item, int n, Map<String, Integer> stock, int depth) {
        if (stock.getOrDefault(item, 0) >= n) {
            return true;
        }
        if (depth == 0) {
            return false;
        }
        Recipes.Way way = Recipes.best(item, false, stock);
        return way != null && Recipes.needs(way, n, stock).entrySet().stream().allMatch(e -> covers(e.getKey(), e.getValue(), stock, depth - 1));
    }

    private static Job stored(String item, int count) {
        Works.Get g = new Works.Get(item, count, Set.of());
        g.stored = true;
        return g;
    }

    static Job made(String item, int count) {
        Works.Get g = new Works.Get(item, count, Set.of());
        g.home = true;
        return g;
    }

    /** Cooks what there is of it. Hungry it may eat some of it raw meanwhile: then it cooks the rest and hunts for no more. */
    private Job cook(String raw, String cooked, int most) {
        int had = Acts.have(cooked);
        return new Job.Script() {
            private int tries;
            private boolean oven, digs;

            @Override
            Job next() {
                if (digs) { // back from getting a furnace
                    digs = false;
                    if (!Job.ok(last)) {
                        return fail(last.replace(FAILED, ""));
                    }
                } else if (tries > 0 && Job.ok(last)) {
                    return done(last);
                } else if (tries > 0 && !oven && last.contains("furnace") && Survival.needs() && !Mine.Work.night()) {
                    oven = digs = true;
                    return new Works.Get("furnace", 1, Set.of()); // it also digs the stones for it
                }
                int n = Math.min(most, stock(true).getOrDefault(raw, 0));
                if (n == 0 || tries++ >= 4) {
                    return Acts.have(cooked) > had ? done("ok: have " + Acts.have(cooked) + " " + cooked) : fail(last == null ? "no " + raw : last.replace(FAILED, ""));
                }
                return made(cooked, Acts.have(cooked) + n);
            }
        };
    }

    private boolean due(String what) {
        return later.getOrDefault(what, 0L) <= Acts.level().getGameTime();
    }

    private final Map<String, List<Long>> often = new HashMap<>();

    /** The same care again and again changes nothing: after three times in a minute it waits five. */
    private Job starts(String what, Job j) {
        long now = Acts.level().getGameTime();
        List<Long> times = often.computeIfAbsent(what, k -> new java.util.ArrayList<>());
        times.removeIf(t -> now - t > 6000);
        if (times.size() >= 3 && now - times.get(times.size() - 3) < 1200) {
            return null;
        }
        times.add(now);
        need = what;
        Companion.log("looks after itself: " + what);
        return j;
    }

    /** By night without a weapon it looks for no fight and stays where it is safe. */
    static boolean shy() {
        return Settings.now.level <= 2 && Mine.Work.night() && Acts.have(s -> Things.id(s).matches(".*_(sword|axe)")) == 0;
    }

    /** By night without armour long work out in the dark can wait. */
    static boolean unfit() {
        return Settings.now.level <= 2 && Mine.Work.night() && Works.bare();
    }

    private static final String[] PIECES = {"helmet", "chestplate", "leggings", "boots"};
    private static final int[] COST = {5, 8, 7, 4};

    /** Something to wear for every place where nothing is worn: what lies there, or made from what is stored, as long as enough stays. */
    private Job clothes() {
        Map<String, Integer> there = null, all = null;
        for (int i = 0; i < 4; i++) {
            String need = "a " + PIECES[i];
            if (!Acts.me().getItemBySlot(WORN.get(i)).isEmpty() || !due(need)) {
                continue;
            }
            if (there == null) {
                there = stock(false);
                all = stock(true);
            }
            for (String of : List.of("iron", "chainmail", "copper", "leather", "golden")) { // diamonds are for the player to give
                String id = of + "_" + PIECES[i];
                if (Recipes.exists(id) && there.getOrDefault(id, 0) > 0) {
                    return starts(need, stored(id, Acts.have(id) + 1));
                }
            }
            for (String of : List.of("iron", "copper", "leather")) {
                String id = of + "_" + PIECES[i], from = of.equals("leather") ? "leather" : of + "_ingot";
                if (Recipes.exists(id) && all.getOrDefault(from, 0) >= COST[i] + (quiet ? 3 : 48)) {
                    later.put(need, Acts.level().getGameTime() + 24000); // not a set for every death
                    return starts(need, made(id, Acts.have(id) + 1));
                }
            }
            if (Acts.level().getGameTime() - dressed > 24000 && !Chests.around(spot, 24).isEmpty()) { // with a clock of its own: food and tools come first
                dressed = Acts.level().getGameTime();
                return starts("looking for armour", Chests.look(spot, 24));
            }
            later.put(need, Acts.level().getGameTime() + 6000);
        }
        return null;
    }

    /** A shield, a bow and arrows, when they lie there or the little that they take does. */
    private Job arms() {
        if (Settings.now.level > 2) {
            return null;
        }
        Combat.arms();
        String need = !Things.id(Acts.me().getOffhandItem()).equals("shield") && Acts.me().getOffhandItem().isEmpty() ? "shield" : Acts.have("bow") == 0 ? "bow" : Acts.have("arrow") < 12 ? "arrow" : null;
        if (need == null || !due(need)) {
            return null;
        }
        later.put(need, Acts.level().getGameTime() + 6000);
        Map<String, Integer> there = stock(false), all = stock(true);
        int lies = there.getOrDefault(need, 0), n = need.equals("arrow") ? 32 : 1;
        if (lies > 0) {
            return starts("a " + need, stored(need, Acts.have(need) + Math.min(n, lies)));
        }
        if (need.equals("shield") && all.getOrDefault("iron_ingot", 0) < (quiet ? 2 : 12)) {
            return null;
        }
        return covers(need, need.equals("arrow") ? 16 : 1, all, 3) ? starts("a " + need, made(need, Acts.have(need) + (need.equals("arrow") ? 16 : 1))) : null;
    }

    /** What has to be done before the work goes on, or null. */
    Job next() {
        trouble = "";
        if (Works.hostile(shy() ? 5 : 12) != null || Acts.freeSlots() == 0) {
            return null;
        }
        Job j = food();
        if (j == null) {
            j = worn();
        }
        if (j == null) {
            j = gone();
        }
        if (j == null) {
            j = forage();
        }
        if (j == null) {
            j = clothes();
        }
        if (j == null) {
            j = arms();
        }
        if (j == null && Survival.ready()) {
            j = starts("iron armour and tools", Survival.gear());
        }
        if (j == null && sleeps) {
            j = bed();
        }
        return j;
    }

    /** Nothing in the chests: it goes and finds something. */
    private Job forage() {
        if (Settings.now.level > 2 || meals() > 0 || !Survival.needs() || Mine.Work.night() && Acts.me().getFoodData().getFoodLevel() > 4 || shy() || Acts.level().getGameTime() < Multa.cur.foraged) {
            return null;
        }
        Multa.cur.foraged = Acts.level().getGameTime() + 3000;
        return starts("finding food", Survival.forage(spot));
    }

    private void wants(String what, String why) {
        later.put(what, Acts.level().getGameTime() + 6000);
        trouble = why;
        tell(what, why);
    }

    private void tell(String what, String why) {
        long now = Acts.level().getGameTime();
        Map<String, Long> said = quiet ? hush : Multa.cur.brain.complaints(); // the work begins anew after every interruption, the complaint does not
        if (now - said.getOrDefault(what, -99999L) > 72000) {
            said.put(what, now);
            Companion.log("looks after itself, but: " + why);
            if (quiet) {
                return;
            }
            Talk.say(why);
            Multa.cur.brain.aside("you said in the chat by yourself: \"" + why + "\"");
        }
    }

    private Job food() {
        if (meals() >= LITTLE) {
            return null;
        }
        Map<String, Integer> there = stock(false), all = stock(true);
        boolean ready = there.keySet().stream().anyMatch(Upkeep::meal);
        for (var e : ready ? Map.<String, String>of().entrySet() : Survival.COOKED.entrySet()) { // raw meat and fish from the bag and the chests
            int n = Math.min(16, all.getOrDefault(e.getKey(), 0));
            if (n > 0 && due("cooking " + e.getKey())) {
                later.put("cooking " + e.getKey(), Acts.level().getGameTime() + 1200);
                return starts("cooking " + e.getKey(), cook(e.getKey(), e.getValue(), n));
            }
        }
        if (!due("food")) {
            return null;
        }
        String best = there.entrySet().stream()
                .filter(e -> meal(e.getKey()))
                .max(java.util.Comparator.comparingInt(e -> Math.min(MEALS, e.getValue()) * Recipes.stack(e.getKey()).get(DataComponents.FOOD).nutrition()))
                .map(Map.Entry::getKey)
                .orElse(null);
        if (best != null) {
            return starts("food", stored(best, Acts.have(best) + Math.min(MEALS, there.get(best))));
        }
        for (int n : new int[] {16, 8, 3}) {
            if (n > Acts.have("bread") && covers("bread", n, all, 2)) {
                return starts("food", made("bread", n));
            }
        }
        if (looks()) {
            return starts("looking for food", Chests.look(spot, 24));
        }
        wants("food", "I have " + (meals() == 0 ? "no food" : "only " + meals() + " food") + " left and find none in the chests around " + Things.at(spot) + ". Please put some into one of them; I go on working meanwhile.");
        return null;
    }

    /** Somebody may have put something into a chest since: it looks again, but not all the time. */
    private boolean looks() {
        long now = Acts.level().getGameTime();
        if (now - looked < 5000 || Chests.around(spot, 24).isEmpty()) {
            return false;
        }
        looked = now;
        return true;
    }

    private static final List<EquipmentSlot> WORN = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET);

    private Job worn() {
        for (int i = 0; i < 40; i++) {
            ItemStack s = i < 36 ? Acts.me().getInventory().getItem(i) : Acts.me().getItemBySlot(WORN.get(i - 36));
            String id = Things.id(s);
            if (s.isEmpty() || !low(s) || !due("repair " + id)) {
                continue;
            }
            boolean cheap = !s.isEnchanted() && id.matches("(wooden|stone|golden|leather)_.*|shears|fishing_rod|bow|crossbow");
            String no = cheap ? "it is not worth it" : Works.mendable(s, spot, REACH);
            if (no == null) {
                if (i < 36) {
                    return starts("repair " + id, Works.repair(id, true));
                }
                int slot = 5 + i - 36;
                return starts("repair " + id, Tools.then(Job.pause(Acts.handTime()), () -> {
                    Acts.click(slot, 0, ContainerInput.QUICK_MOVE); // off for the anvil; it goes on again afterwards
                    return Works.repair(id, true);
                }));
            }
            if (!s.isEnchanted() || i < 36 && usable(kind(s)) == 0) {
                Job j = i < 36 && !kind(s).isEmpty() && usable(kind(s)) == 0 && due("a new " + kind(s)) ? another(kind(s)) : null;
                if (j != null) {
                    return j;
                }
            }
            if (!cheap || i < 36 && !kind(s).isEmpty() && usable(kind(s)) == 0) {
                wants("repair " + id, "My " + id.replace('_', ' ') + " is nearly broken (" + left(s) + " uses left)" + (cheap ? " and I find no other one." : " and I cannot repair it: " + no + "."));
            } else {
                later.put("repair " + id, Acts.level().getGameTime() + 6000);
            }
        }
        return null;
    }

    private static int usable(String kind) {
        return Acts.have(s -> kind(s).equals(kind) && !low(s));
    }

    private Job gone() {
        for (String k : kit) {
            if (Acts.have(s -> kind(s).equals(k) && left(s) >= 3) > 0 || !due("a new " + k)) {
                continue;
            }
            Job j = another(k);
            if (j != null) {
                return j;
            }
            if (looks()) {
                return starts("looking for a " + k, Chests.look(spot, 24));
            }
            wants("a new " + k, "I have no usable " + k.replace('_', ' ') + " any more, and there is neither one nor the material for it in the chests I know.");
        }
        return null;
    }

    /** Another one of this kind: from a chest, else made from what is stored. Diamonds and better it does not use up by itself. */
    private Job another(String kind) {
        Map<String, Integer> there = stock(false), all = stock(true);
        List<String> ids = kind.matches("fishing_rod|shears|bow|crossbow")
                ? List.of(kind)
                : List.of("iron_" + kind, "copper_" + kind, "stone_" + kind, "diamond_" + kind, "wooden_" + kind);
        for (String id : ids) {
            if (Recipes.exists(id) && there.getOrDefault(id, 0) > 0) {
                later.put("a new " + kind, Acts.level().getGameTime() + 2400); // what lay there may be worn as well
                return starts("a new " + kind, stored(id, Acts.have(id) + 1));
            }
        }
        for (String id : ids) {
            if (Recipes.exists(id) && !id.startsWith("diamond") && covers(id, all.getOrDefault(id, 0) + 1, all, 3)) {
                return starts("a new " + kind, made(id, Acts.have(id) + 1));
            }
        }
        return null;
    }

    /** Its job has ended. */
    void ended(String r) {
        Tools.armour();
        Companion.log("looks after itself: " + need + " -> " + Tools.cut(r, 200));
        if (!Job.ok(r) && need.matches("iron armour and tools|a bed|wool for a bed")) {
            return; // nobody has to hear that; it tries again another day
        }
        if (!Job.ok(r) && !need.startsWith("looking")) {
            wants(need, "I could not see to " + need.replace('_', ' ') + ": " + Tools.cut(r.replace(Job.FAILED, ""), 200) + ". I go on working and try again later.");
        } else if (need.startsWith("repair")) {
            later.put(need, Acts.level().getGameTime() + 600);
        }
    }

    String progress() {
        return "seeing to " + need;
    }
}
