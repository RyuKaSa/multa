package multa.companion;

import static multa.companion.Job.FAILED;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;

/** Villagers and their offers: finding, reading, remembering and buying. */
final class Market {
    private Market() {}

    /** A trader whose offers it has read; kept in the private memory. */
    static final class Seller {
        String id = "", job = "", at = "", dimension = "";
        List<String> offers = new ArrayList<>();
        long time;

        String brief() {
            return job + " at " + at + " (" + String.join(", ", offers.stream().map(o -> o.replaceFirst(" \\(sold out for now\\)$", "").replaceFirst("^.*-> \\d+ ", "")).distinct().toList()) + ")";
        }

        String line() {
            long minutes = (Acts.level().getGameTime() - time) / 1200;
            return job + " at " + at + (minutes < 2 ? "" : " (read " + (minutes < 120 ? minutes + " minutes" : minutes / 60 + " hours") + " ago)") + ": " + String.join("; ", offers);
        }
    }

    /** The nearest trader it remembers whose job or offers fit the words, or null. */
    static Seller find(String wish) {
        List<String> words = words(wish);
        String here = Guard.dimension(Acts.level());
        return words.isEmpty() ? null : known().stream()
                .filter(s -> s.dimension.equals(here))
                .filter(s -> fits(s.job, words) || s.offers.stream().anyMatch(o -> fits(s.job + " " + o, words)))
                .min(Comparator.comparingDouble(s -> Things.pos(s.at).distSqr(Works.here())))
                .orElse(null);
    }

    /** Does the job, then walks back to where it stood. */
    static Job back(Job job) {
        BlockPos start = Works.here();
        return new Job() {
            private String result;
            private Job way;

            @Override
            public String tick() {
                if (result == null) {
                    result = job.tick();
                    if (result != null) {
                        way = Trail.travel(start, 2.5, false);
                    }
                    return null;
                }
                String r = way.tick();
                return r == null ? null : result + (Job.ok(r) ? ". Back at " : ". Could not get back to ") + Things.at(start);
            }

            @Override
            public void cancel() {
                (way != null ? way : job).cancel();
            }

            @Override
            public String progress() {
                return way != null ? "walking back to " + Things.at(start) + "; " + result : job.progress();
            }
        };
    }

    private static List<Seller> known() {
        return Multa.cur.brain.sellers;
    }

    /** What everybody can see by the clothes; null for a child, somebody without a job, or no trader. */
    static String job(LivingEntity e) {
        if (Things.id(e).equals("wandering_trader")) {
            return "wandering_trader";
        }
        if (!(e instanceof Villager v) || v.isBaby()) {
            return null;
        }
        String n = v.getVillagerData().profession().unwrapKey().map(k -> k.identifier().getPath()).orElse("none");
        return n.matches("none|nitwit") ? null : n;
    }

    /** "Efficiency IV book" and "efficiency_4" mean the same. */
    static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        for (String w : text.toLowerCase().replace("minecraft:", "").split("[^a-z0-9:]+")) {
            String x = switch (w) {
                case "i" -> "1";
                case "ii" -> "2";
                case "iii" -> "3";
                case "iv" -> "4";
                case "v" -> "5";
                case "a", "an", "the", "of", "with", "and", "for", "trade", "trades", "villager", "s" -> "";
                default -> w;
            };
            if (!x.isEmpty()) {
                out.add(x);
            }
        }
        return out;
    }

    static boolean fits(String text, List<String> want) {
        List<String> has = words(text);
        return want.stream().allMatch(w -> has.contains(w) || has.contains(w.replaceAll("s$", "")) || has.contains(w + "s"));
    }

    private static String price(MerchantOffer o) {
        return o.getCostA().getCount() + " " + Things.id(o.getCostA())
                + (o.getCostB().isEmpty() ? "" : " + " + o.getCostB().getCount() + " " + Things.id(o.getCostB()));
    }

    private static String text(MerchantOffer o) {
        return price(o) + " -> " + o.getResult().getCount() + " " + Tools.describe(o.getResult()) + (o.isOutOfStock() ? " (sold out for now)" : "");
    }

    /** Behind a trader who walks about, until it is in reach. */
    static Job after(LivingEntity e, int limit) {
        return new Job() {
            private Acts.Walk walk;
            private BlockPos aim;
            private int time, failed;

            @Override
            public String tick() {
                if (Acts.touches(e)) {
                    cancel();
                    return "ok";
                }
                if (!e.isAlive() || time++ > limit) {
                    cancel();
                    return FAILED + "did not reach it";
                }
                if (walk == null || !aim.closerThan(e.blockPosition(), 4.1) && time % 20 == 0) {
                    cancel();
                    aim = e.blockPosition().immutable();
                    walk = Acts.Walk.to(e);
                }
                String r = walk.tick();
                if (r != null) {
                    walk = null;
                    if (!Job.ok(r) && ++failed > 1) {
                        Acts.still();
                        return r;
                    }
                }
                return null;
            }

            @Override
            public void cancel() {
                if (walk != null) {
                    walk.cancel();
                    walk = null;
                }
                Acts.still();
            }
        };
    }

    /** Without "want" it reads all offers around; with it, it stops at the first that fits, and buys if "times" is above 0. */
    static Job visit(String want, int times, boolean again) {
        return visit(want, times, again, "");
    }

    /** The items that are paid for this, as far as it has read offers; and the one named, if there is such an item. */
    static Set<String> costs(String want, String pay) {
        Set<String> out = new java.util.LinkedHashSet<>();
        if (Recipes.exists(pay)) {
            out.add(pay);
        }
        for (Seller s : known()) {
            for (String o : s.offers) {
                String[] p = o.split(" -> ", 2);
                if (p.length == 2 && s.dimension.equals(Guard.dimension(Acts.level())) && fits(p[1], words(want)) && fits(p[0], words(pay))) {
                    for (String part : p[0].split(" \\+ ")) {
                        String[] n = part.split(" ", 2);
                        if (n.length == 2 && Recipes.exists(n[1])) {
                            out.add(n[1]);
                        }
                    }
                }
            }
        }
        return out;
    }

    /** Can one of these offers be paid from the bag? "pay" is what it shall be paid with, if that matters. */
    private static boolean payable(String offer, List<String> words, String pay) {
        String[] p = offer.split(" -> ", 2);
        if (p.length < 2 || p[1].endsWith("(sold out for now)") || !fits(p[1], words) || !pay.isEmpty() && !fits(p[0], words(pay))) {
            return false;
        }
        for (String part : p[0].split(" \\+ ")) {
            String[] n = part.split(" ", 2);
            if (Acts.have(n[1]) < Integer.parseInt(n[0])) {
                return false;
            }
        }
        return true;
    }

    /** With times of 1000 or more it trades as often as it can, also with several villagers. */
    static Job visit(String want, int times, boolean again, String pay) {
        List<String> words = words(want);
        return new Job.Script() {
            private final Set<Integer> done = new HashSet<>(), later = new HashSet<>();
            private final List<String> read = new ArrayList<>(), missed = new ArrayList<>();
            private LivingEntity at;
            private String result;
            private int jobless, asleep, opens;
            private boolean started, second, went;
            private Seller going;
            private final Set<String> tried = new HashSet<>();
            private String dear;
            private final List<String> prices = new ArrayList<>();
            private int total;
            private String traded = "";

            private Seller memory(LivingEntity e) {
                return known().stream().filter(s -> s.id.equals(e.getStringUUID())).findFirst().orElse(null);
            }

            /** Those likely to have it first: the one it remembers, then librarians for books, then the nearest. */
            private double order(LivingEntity e) {
                Seller s = memory(e);
                double far = Math.sqrt(e.distanceToSqr(Acts.me()));
                boolean fits = s != null && !words.isEmpty() && s.offers.stream().anyMatch(o -> fits(o, words));
                boolean pays = times > 0 && s != null && s.offers.stream().anyMatch(o -> payable(o, words, pay));
                fits &= times == 0;
                boolean book = want.matches(".*(book|efficiency|unbreaking|mending|fortune|silk|sharpness|protection|looting|power|infinity|feather|respiration|aqua|smite|bane|thorns|flame|punch|channeling|riptide|loyalty|impaling|sweeping|depth|frost|soul|knockback|fire).*");
                return far - (fits || pays ? 1000 : 0) - (book && "librarian".equals(job(e)) ? 500 : 0) + (s != null && !fits && !pays ? 100 : 0);
            }

            private Job next(LivingEntity e, boolean ok) {
                if (!ok) {
                    (second ? done : later).add(e.getId());
                    if (second) {
                        Multa.cur.brain.unreached.put(e.getStringUUID(), Acts.level().getGameTime());
                        missed.add(job(e) + " at " + Things.at(e.blockPosition()));
                    }
                }
                at = null;
                return Job.pause(1);
            }

            @Override
            Job next() {
                if (result != null) {
                    Multa.cur.brain.save();
                    return result.startsWith(FAILED) ? fail(result) : done(result);
                }
                if (!started) {
                    started = true;
                    if (!words.isEmpty() && times == 0 && !again) {
                        List<String> hits = new ArrayList<>();
                        for (Seller s : known()) {
                            List<String> o = s.offers.stream().filter(x -> fits(x, words)).toList();
                            if (!o.isEmpty() && s.dimension.equals(Guard.dimension(Acts.level()))) {
                                hits.add(s.job + " at " + s.at + ": " + String.join("; ", o));
                            }
                        }
                        if (!hits.isEmpty()) {
                            return done("ok: I have read this before: " + String.join(" | ", hits) + ". They walk about; trade with item buys it there.");
                        }
                    }
                }
                if (went && going != null && !Job.ok(last) && tried.size() < 4) { // not there any more: the next one it remembers
                    went = false;
                }
                going = null;
                if (!went && !words.isEmpty()) { // one it remembers further away: straight there
                    went = true;
                    Seller s = known().stream()
                            .filter(k -> !tried.contains(k.id) && k.dimension.equals(Guard.dimension(Acts.level())) && !Spots.gone(k))
                            .filter(k -> k.offers.stream().anyMatch(o -> times == 0 ? fits(o, words) : payable(o, words, pay)))
                            .findFirst().orElse(tried.isEmpty() ? Market.find(want) : null);
                    if (s != null && !Things.pos(s.at).closerThan(Works.here(), 40)) {
                        going = s;
                        tried.add(s.id);
                        return Spots.to(s);
                    }
                }
                if (at != null && !Job.ok(last)) {
                    Companion.log("did not get to the " + job(at) + " at " + Things.at(at.blockPosition()) + ": " + last.replace(FAILED, "") + "; standing at " + Things.at(Works.here()));
                    return next(at, false);
                }
                if (at == null) {
                    List<LivingEntity> all = Stream.concat(Works.near("villager", 48).stream(), Works.near("wandering_trader", 48).stream()).distinct().toList();
                    jobless = (int) all.stream().filter(e -> job(e) == null).count();
                    asleep = (int) all.stream().filter(e -> job(e) != null && e.isSleeping() && !done.contains(e.getId())).count();
                    List<LivingEntity> open = all.stream().filter(e -> job(e) != null && !e.isSleeping() && !done.contains(e.getId())).toList();
                    at = open.stream().filter(e -> !later.contains(e.getId())).min(Comparator.comparingDouble(this::order)).orElse(null);
                    if (at == null && !second && !open.isEmpty()) { // once more to those it could not reach: they may have come out
                        second = true;
                        later.clear();
                        at = open.stream().min(Comparator.comparingDouble(this::order)).orElse(null);
                    }
                    // whom it has read lately and who takes nothing that is in the bag, and whom it could not get to a moment ago: no walk to all of them again
                    if (at != null && times > 0 && Multa.cur.brain.unreached.getOrDefault(at.getStringUUID(), -99999L) > Acts.level().getGameTime() - 6000) {
                        done.add(at.getId());
                        missed.add(job(at) + " at " + Things.at(at.blockPosition()));
                        at = null;
                        return Job.pause(0);
                    }
                    if (at != null && times > 0 && memory(at) != null && Acts.level().getGameTime() - memory(at).time < 24000
                            && (Acts.level().getGameTime() - memory(at).time < 3000 || memory(at).offers.stream().noneMatch(o -> o.endsWith("(sold out for now)"))) // restocked since?
                            && memory(at).offers.stream().noneMatch(o -> payable(o, words, pay))) {
                        for (String o : memory(at).offers) {
                            String[] p = o.split(" -> ", 2);
                            if (p.length == 2 && fits(p[1], words) && (pay.isEmpty() || fits(p[0], words(pay)))) {
                                prices.add(job(at) + " at " + Things.at(at.blockPosition()) + ": " + o);
                            }
                        }
                        done.add(at.getId());
                        at = null;
                        return Job.pause(0);
                    }
                    if (at == null) {
                        return end();
                    }
                    opens = 0;
                    return after(at, second ? 500 : 400);
                }
                if (!(Acts.me().containerMenu instanceof MerchantMenu menu)) {
                    if (opens++ > 1) {
                        return next(at, false);
                    }
                    if (!Acts.touches(at)) {
                        return after(at, 100);
                    }
                    Acts.still();
                    Acts.hold(s -> !Things.id(s).equals("name_tag") && !Things.id(s).endsWith("spawn_egg"));
                    Acts.face(at.getEyePosition());
                    Acts.me().interactOn(at, InteractionHand.MAIN_HAND, at.getBoundingBox().getCenter());
                    return Job.pause(5);
                }
                look(menu);
                Acts.me().closeContainer();
                done.add(at.getId());
                at = null;
                return Job.pause(Math.max(5, Acts.handTime()));
            }

            private void look(MerchantMenu menu) {
                Seller s = memory(at);
                if (s == null) {
                    s = new Seller();
                    s.id = at.getStringUUID();
                    known().add(s);
                    while (known().size() > 60) {
                        known().removeFirst();
                    }
                }
                s.job = job(at);
                s.at = Things.at(at.blockPosition());
                s.dimension = Guard.dimension(Acts.level());
                s.time = Acts.level().getGameTime();
                s.offers.clear();
                for (MerchantOffer o : menu.getOffers()) {
                    s.offers.add(text(o));
                }
                read.add(s.line());
                Companion.log("read the offers of the " + s.line());
                if (words.isEmpty()) {
                    return;
                }
                for (int i = 0; i < menu.getOffers().size(); i++) {
                    MerchantOffer o = menu.getOffers().get(i);
                    boolean sells = fits(Tools.describe(o.getResult()), words) && (pay.isEmpty() || fits(price(o), words(pay)));
                    if (times == 0 && (sells || fits(text(o), words))) {
                        result = "ok: found: " + s.job + " at " + s.at + ": " + text(o) + ". " + purse(o);
                        return;
                    }
                    if (times > 0 && sells) {
                        buy(menu, i, o, s);
                        if (result != null) {
                            return;
                        }
                    }
                }
            }

            private String purse(MerchantOffer o) {
                return "In your bag: " + Acts.have(Things.id(o.getCostA())) + " " + Things.id(o.getCostA())
                        + (o.getCostB().isEmpty() ? "" : ", " + Acts.have(Things.id(o.getCostB())) + " " + Things.id(o.getCostB()));
            }

            private void buy(MerchantMenu menu, int i, MerchantOffer o, Seller s) {
                String what = Things.id(o.getResult()), where = s.job + " at " + s.at + ": " + text(o);
                if (o.isOutOfStock()) {
                    dear = "sold out for now, the villager restocks at its work block: " + where;
                    return;
                }
                if (Acts.have(Things.id(o.getCostA())) < o.getCostA().getCount() || !o.getCostB().isEmpty() && Acts.have(Things.id(o.getCostB())) < o.getCostB().getCount()) {
                    if (total == 0) { // perhaps another one takes what is in the bag
                        prices.add(where + ". " + purse(o));
                    }
                    return;
                }
                int bought = 0;
                Acts.handTime();
                while (total + bought < times && !o.isOutOfStock()) {
                    menu.setSelectionHint(i);
                    menu.tryMoveItems(i);
                    ItemStack out = menu.getSlot(2).getItem().copy();
                    int to = room(menu, out);
                    if (out.isEmpty() || to < 0) {
                        break;
                    }
                    Acts.click(2, 0, ContainerInput.PICKUP); // a quick move would trade on until the price runs out
                    Acts.click(to, 0, ContainerInput.PICKUP);
                    bought++;
                }
                if (bought == 0) {
                    dear = "found it, but the trade did not work: " + where + (Acts.freeSlots() == 0 ? "; the bag is full" : "");
                    return;
                }
                total += bought;
                traded += (traded.isEmpty() ? "" : ", then ") + bought + " times with the " + where;
                String sum = "ok: traded " + traded + "; now have " + Acts.have(what) + " " + what;
                if (total >= times || !o.isOutOfStock()) {
                    result = sum + (total < times ? times < 1000 ? " (then the price ran out)" : "" : "");
                } else { // sold out, but others may trade the same
                    dear = null;
                }
            }

            private int room(MerchantMenu menu, ItemStack out) {
                int free = -1;
                for (int i = 3; i < menu.slots.size(); i++) {
                    ItemStack in = menu.getSlot(i).getItem();
                    if (in.isEmpty()) {
                        free = free < 0 ? i : free;
                    } else if (ItemStack.isSameItemSameComponents(in, out) && in.getCount() + out.getCount() <= in.getMaxStackSize()) {
                        return i;
                    }
                }
                return free;
            }

            private Job end() {
                Multa.cur.brain.save();
                List<String> more = new ArrayList<>();
                if (!missed.isEmpty()) {
                    more.add("could not reach: " + String.join(", ", missed));
                }
                if (asleep > 0) {
                    more.add(asleep + " with a job are asleep and trade only by day");
                }
                if (jobless > 0) {
                    more.add(jobless + " have no job and so nothing to trade");
                }
                if (total > 0) {
                    return done("ok: traded " + traded + "; then nobody had more of it");
                }
                if (!prices.isEmpty()) {
                    return fail("found it, but could not pay any of these from the bag: " + Tools.cut(String.join(" | ", prices.stream().distinct().toList()), 500)
                            + (missed.isEmpty() ? "" : ". Could not reach: " + String.join(", ", missed)));
                }
                if (dear != null) {
                    return fail(dear);
                }
                String rest = more.isEmpty() ? "" : ". Also: " + String.join("; ", more);
                if (read.isEmpty()) {
                    return fail("read no offers within 48 blocks" + (more.isEmpty() ? ": no traders here" : rest));
                }
                return words.isEmpty()
                        ? done("ok: " + String.join(" | ", read) + rest)
                        : fail("nobody here " + (times > 0 ? "sells " : "trades ") + want + ". Offers: " + String.join(" | ", read) + rest);
            }

            @Override
            public void cancel() {
                super.cancel();
                Acts.me().closeContainer();
                Multa.cur.brain.save();
            }

            @Override
            public String progress() {
                return (read.isEmpty() ? "no offers read yet" : "read " + read.size() + " traders: " + String.join(" | ", read))
                        + (at == null ? "" : "; going to the " + job(at) + " at " + Things.at(at.blockPosition()));
            }
        };
    }

    /** For the memory at the start of a conversation. */
    static String line() {
        return String.join(" | ", known().stream().skip(Math.max(0, known().size() - 15)).map(Seller::line).toList());
    }
}
