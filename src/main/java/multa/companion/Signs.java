package multa.companion;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Writes and reads signs, and puts furniture such as a chest, a bed or a workbench at a free place. */
final class Signs {
    private Signs() {}

    /** So wide is a line on a sign, in pixels of the game's letters. */
    private static final int WIDE = 90;

    private static int width(String s) {
        int n = 0;
        for (char c : s.toCharArray()) {
            n += "i.,:;!|'".indexOf(c) >= 0 ? 2 : "l`".indexOf(c) >= 0 ? 3 : " It[]".indexOf(c) >= 0 ? 4 : "fk\"()*<>{}".indexOf(c) >= 0 ? 5 : c == '@' || c == '~' ? 7 : 6;
        }
        return n;
    }

    /** Four lines a side; line breaks of the writer stay. */
    static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        for (String part : text.replace("\\n", "\n").split("\\s*[\n/|]\\s*")) {
            StringBuilder line = new StringBuilder();
            for (String w : part.trim().split("\\s+")) {
                while (width(w) > WIDE) { // one word longer than a line
                    int n = w.length() - 1;
                    while (width(w.substring(0, n)) > WIDE) {
                        n--;
                    }
                    if (!line.isEmpty()) {
                        out.add(line.toString());
                        line.setLength(0);
                    }
                    out.add(w.substring(0, n));
                    w = w.substring(n);
                }
                if (!line.isEmpty() && width(line + " " + w) > WIDE) {
                    out.add(line.toString());
                    line.setLength(0);
                }
                line.append(line.isEmpty() ? "" : " ").append(w);
            }
            out.add(line.toString());
        }
        return out;
    }

    static String text(SignBlockEntity s) {
        List<String> out = new ArrayList<>();
        for (boolean front : new boolean[] {true, false}) {
            StringBuilder t = new StringBuilder();
            for (var l : (front ? Game.front(s) : Game.back(s)).getMessages(false)) {
                t.append(l.getString()).append(' ');
            }
            if (!t.toString().isBlank()) {
                out.add(t.toString().trim().replaceAll("\\s+", " "));
            }
        }
        return String.join(" | behind: ", out);
    }

    record Read(BlockPos at, String text, boolean ours) {}

    static List<Read> around(BlockPos middle, int radius) {
        List<Read> out = new ArrayList<>();
        for (BlockPos p : Works.find(s -> Things.id(s).matches(".*_sign"), Math.min(48, radius + (int) Math.sqrt(middle.distSqr(Works.here()))), 40)) {
            if (p.closerThan(middle, radius) && Acts.level().getBlockEntity(p) instanceof SignBlockEntity s && !text(s).isEmpty()) {
                out.add(new Read(p, text(s), Guard.own(Acts.level(), p)));
            }
        }
        return out;
    }

    static String read(int radius) {
        List<Read> all = around(Works.here(), radius);
        return all.isEmpty() ? Job.FAILED + "no written signs within " + radius + " blocks"
                : "ok: " + String.join("\n", all.stream().map(r -> Things.at(r.at) + (r.ours ? " (yours)" : "") + ": " + r.text).toList());
    }

    static Job write(JsonObject a) {
        String text = Tools.text(a, "text", "").trim();
        if (text.isEmpty()) {
            return Tools.now(read(Tools.number(a, "radius", 24, 4, 48)));
        }
        List<String> lines = lines(text);
        if (lines.size() > 8) {
            return Tools.now(Job.FAILED + "too long: a sign holds four lines of about 15 letters on each side; this needs " + lines.size() + " lines. Shorten it, or use several signs");
        }
        BlockPos at = a.has("x") || a.has("position") ? Tools.pos(a) : null;
        if (at != null && Acts.level().getBlockEntity(at) instanceof SignBlockEntity s) {
            if (!Guard.own(Acts.level(), at) && !Tools.text(a, "asked", "").equals("true")) {
                return Tools.now(Job.FAILED + "a player put that sign up; only if they ask for it, call again with asked=true");
            }
            return Tools.then(Acts.Walk.near(at, 3, false), () -> Tools.now(written(at, lines)));
        }
        String wish = Things.clean(Tools.text(a, "item", ""));
        String kind = wish.matches(".*_sign") ? wish : kind();
        return Tools.then(Acts.have(kind) > 0 ? Job.pause(0) : new Works.Get(kind, 1, Set.of()), () -> {
            if (at != null) {
                return Tools.then(beside(at), () -> {
                    String r = Acts.place(at, s -> Things.id(s).equals(kind));
                    return Job.ok(r) ? Tools.then(Job.pause(4), () -> Tools.now(written(at, lines))) : Tools.now(r);
                });
            }
            BlockPos near = near(a);
            return Tools.then(new Put(kind, near == null ? Works.here() : near), () -> Tools.now(written(Put.stood, lines)));
        });
    }

    private static String written(BlockPos at, List<String> lines) {
        if (at == null || !(Acts.level().getBlockEntity(at) instanceof SignBlockEntity s)) {
            return Job.FAILED + "the sign is not there";
        }
        if (s.isWaxed()) {
            return Job.FAILED + "that sign is waxed and cannot be changed";
        }
        Game.write(s, Acts.me(), true, lines.subList(0, Math.min(4, lines.size())));
        if (lines.size() > 4) {
            Game.write(s, Acts.me(), false, lines.subList(4, lines.size()));
        }
        String now = text(s);
        return now.isEmpty() ? Job.FAILED + "the game did not take the text" : "ok: the sign at " + Things.at(at) + " says: " + now;
    }

    /** The one it has, else of the wood it has or sees. */
    private static String kind() {
        for (String i : Works.bag().keySet()) {
            if (i.matches(".*_sign") && !i.matches(".*hanging_sign")) {
                return i;
            }
        }
        return wood("_sign");
    }

    /** Of the wood it has, else of the nearest trees. */
    static String wood(String what) {
        List<String> have = new ArrayList<>(Works.bag().keySet());
        for (var c : Chests.with(i -> i.matches(".*_(planks|log)"))) {
            Chests.Seen s = Chests.seen(c.getKey());
            if (s != null && c.getKey().closerThan(Works.here(), 64)) {
                have.addAll(s.items.keySet());
            }
        }
        Works.find(s -> s.is(net.minecraft.tags.BlockTags.LOGS), 40, 3).forEach(p -> have.add(Things.id(Acts.level().getBlockState(p))));
        for (String i : have) {
            String w = i.replaceFirst("^stripped_", "").replaceFirst("_(planks|log|wood)$", "");
            if (i.matches(".*_(planks|log|wood)") && Recipes.exists(w + what)) {
                return w + what;
            }
        }
        return "oak" + what;
    }

    /** "near": a mark, a place, a design that stands, or a position. */
    static BlockPos near(JsonObject a) {
        String n = Tools.text(a, "near", "");
        if (n.isBlank()) {
            return null;
        }
        BlockPos p = n.matches("(?i)me|player|here") && Marks.feet() != null ? Marks.feet() : Plans.where(n);
        if (p == null && Life.active()) { // drawn, but not built yet
            return Life.home() ? Life.base() : Works.here();
        }
        if (p == null) {
            throw new Tools.Unknown(n);
        }
        return p;
    }

    private static Job beside(BlockPos p) {
        return Acts.me().isWithinBlockInteractionRange(p, -0.3) && !Acts.me().getBoundingBox().intersects(new net.minecraft.world.phys.AABB(p)) ? Job.pause(0)
                : new Acts.Walk(q -> q.distSqr(p) <= 9 && !q.equals(p) && !q.above().equals(p), q -> Acts.Walk.flat(q, p), false, Things.at(p));
    }

    /** Puts one thing at a free spot near there: on firm ground, inside against a wall if there is one, not in front of a door. */
    static final class Put extends Job.Script {
        static BlockPos stood;
        private final String item;
        private final BlockPos near;
        private List<BlockPos> spots;
        private BlockPos at;
        private boolean there;

        Put(String item, BlockPos near) {
            this.item = item;
            this.near = near;
            Put.stood = null;
        }

        private static boolean free(BlockPos p) {
            BlockState s = Acts.level().getBlockState(p);
            return s.canBeReplaced() && s.getFluidState().isEmpty();
        }

        private boolean good(BlockPos p) {
            if (!free(p) || !free(p.above()) || !Acts.level().getBlockState(p.below()).isFaceSturdy(Acts.level(), p.below(), Direction.UP)
                    || Things.id(Acts.level().getBlockState(p.below())).matches("farmland|.*chest|barrel|.*path|crafting_table|.*furnace")) {
                return false;
            }
            int ways = 0;
            for (Direction d : new Direction[] {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
                for (int i = 1; i < 3; i++) {
                    if (Acts.level().getBlockState(p.relative(d, i)).getBlock() instanceof DoorBlock) {
                        return false;
                    }
                }
                ways += free(p.relative(d)) && free(p.relative(d).above()) ? 1 : 0;
            }
            return ways >= (item.endsWith("_bed") ? 2 : 1) && (Builder.site() == null || !Builder.site().planned(p));
        }

        private static boolean wall(BlockPos p) {
            for (Direction d : new Direction[] {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
                if (!free(p.relative(d)) && !free(p.relative(d).above())) {
                    return true;
                }
            }
            return false;
        }

        @Override
        Job next() {
            if (!there) {
                there = true;
                return Works.here().closerThan(near, 8) ? Job.pause(1) : Trail.travel(near, 4, false);
            }
            if (spots == null) {
                if (!Job.ok(last)) {
                    return fail(last);
                }
                spots = new ArrayList<>(BlockPos.betweenClosedStream(near.offset(-7, -3, -7), near.offset(7, 3, 7)).map(BlockPos::immutable).filter(this::good).toList());
                boolean in = !Acts.level().canSeeSky(near.above());
                spots.sort(Comparator.comparingDouble(p -> Math.sqrt(p.distSqr(near)) - (wall(p) ? in ? 6 : 2 : 0) + (in && Acts.level().canSeeSky(p) ? 12 : 0) + 2 * Math.abs(p.getY() - near.getY())));
            } else if (at != null && Job.ok(last)) {
                if (!there(at)) {
                    String r = Acts.me().getBoundingBox().intersects(new net.minecraft.world.phys.AABB(at)) ? Job.FAILED : Acts.place(at, s -> Things.id(s).equals(item));
                    if (Job.ok(r) || there(at)) {
                        Put.stood = at;
                        return done("ok: " + item + " stands at " + Things.at(at));
                    }
                }
            }
            if (spots.isEmpty()) {
                return fail("no free place for a " + item + " near " + Things.at(near));
            }
            at = spots.removeFirst();
            spots = new ArrayList<>(spots.subList(0, Math.min(8, spots.size())));
            return beside(at);
        }

        private boolean there(BlockPos p) {
            return Things.id(Acts.level().getBlockState(p)).equals(item);
        }
    }

    static Job setUp(JsonObject a) {
        String wish = Things.clean(Tools.text(a, "item", ""));
        String item = wish.equals("bed") ? Works.bag().keySet().stream().filter(i -> i.endsWith("_bed")).findFirst().orElseGet(() -> java.util.Objects.requireNonNullElse(Survival.wool(Works.bag()), "white_bed")) : wish.equals("sign") ? kind() : wish;
        if (!Recipes.exists(item)) {
            return Tools.now(Job.FAILED + "there is no item called " + item);
        }
        BlockPos near = near(a);
        BlockPos to = near == null ? Works.here() : near;
        return Tools.then(Acts.have(item) > 0 ? Job.pause(0) : new Works.Get(item, 1, Set.of()), () -> new Put(item, to));
    }
}
