package multa.companion;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/** The four tools for building: design, copy_building, view_building and build. */
final class Plans {
    private static List<Design> all() {
        return Multa.cur.brain.designs;
    }

    static Design find(String name) {
        String n = Things.clean(name);
        return all().stream().filter(d -> d.name.equals(n)).findFirst().orElseGet(() -> Village.drawing(n));
    }

    static void keep(Design d) {
        all().removeIf(o -> o.name.equals(d.name));
        all().add(d);
        while (all().size() > 24) {
            all().removeFirst();
        }
        Multa.cur.brain.save();
    }

    /** For the start of each conversation. */
    static String line() {
        return String.join(", ", all().stream().map(d -> d.name + (d.at.isEmpty() ? "" : " (built at " + d.at + ")")).toList());
    }

    private static List<String> list(JsonObject a, String key) {
        List<String> out = new ArrayList<>();
        JsonElement e = a.get(key);
        if (e == null || e.isJsonNull()) {
            return out;
        }
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) {
                out.add(x.isJsonPrimitive() ? x.getAsString() : flat(x));
            }
        } else if (e.isJsonPrimitive()) {
            for (String s : e.getAsString().split("[;\n|]")) {
                out.add(s);
            }
        }
        out.removeIf(String::isBlank);
        return out;
    }

    /** Some models send a part as an object instead of a line of text. */
    private static String flat(JsonElement e) {
        if (!e.isJsonObject()) {
            return e.toString();
        }
        JsonObject o = e.getAsJsonObject();
        StringBuilder s = new StringBuilder(o.has("name") ? o.get("name").getAsString().replace(' ', '_') + ": " : "");
        s.append(o.has("kind") ? o.get("kind").getAsString() : o.has("type") ? o.get("type").getAsString() : "");
        o.entrySet().forEach(x -> {
            if (!x.getKey().matches("name|kind|type") && x.getValue().isJsonPrimitive()) {
                s.append(' ').append(x.getKey()).append('=').append(x.getValue().getAsString().replace(' ', ','));
            }
        });
        return s.toString();
    }

    /** The ground there that is nearest to this height; what the sky sees first may be a roof or a bridge far above. */
    private static int ground(int x, int y, int z) {
        for (int i = 0; i < 48; i++) {
            for (int at : new int[] {y - i, y + i}) {
                BlockPos p = new BlockPos(x, at, z);
                if (Acts.level().getBlockState(p).canBeReplaced() && !Acts.level().getBlockState(p.below()).getCollisionShape(Acts.level(), p.below()).isEmpty()
                        && !Acts.level().getBlockState(p.below()).is(net.minecraft.tags.BlockTags.LEAVES)) {
                    return at;
                }
            }
        }
        return Acts.level().dimensionType().hasCeiling() ? y : Acts.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
    }

    static Job design(JsonObject a) {
        String name = Things.clean(Tools.text(a, "name", ""));
        List<String> parts = list(a, "parts"), change = list(a, "change");
        if (name.isEmpty() && !parts.isEmpty()) {
            name = Things.clean(parts.getFirst().replaceAll(":.*", "").trim());
        }
        if (name.isEmpty()) {
            return Tools.now(all().isEmpty() ? "ok: no designs yet" : "ok: your designs: " + line());
        }
        Design old = find(name), d = new Design();
        d.name = name;
        if (old != null) {
            d.origin = old.origin;
            d.stood = old.stood;
            d.mirror = old.mirror;
            d.parts.addAll(old.parts);
            d.materials.putAll(old.materials);
            d.copied.addAll(old.copied);
            d.at = old.at;
            d.turn = old.turn;
            d.dimension = old.dimension;
        }
        if (!parts.isEmpty()) {
            d.parts = parts;
            d.copied.clear();
        }
        try {
            for (String c : change) {
                String n = Design.nameOf(c.trim().replaceFirst("^-\\s*", ""));
                if (c.trim().startsWith("-")) {
                    d.parts.removeIf(p -> Design.nameOf(p).equals(n));
                    continue;
                }
                int i = 0;
                while (i < d.parts.size() && !Design.nameOf(d.parts.get(i)).equals(n)) {
                    i++;
                }
                if (i < d.parts.size()) {
                    d.parts.set(i, c);
                } else {
                    d.parts.add(c);
                }
            }
            swap(d, Tools.text(a, "materials", ""));
            if (d.parts.isEmpty() && d.copied.isEmpty()) {
                return Tools.now(Job.FAILED + "give parts, for example [\"base: floor size=9x1x7 block=cobblestone\", \"walls: walls size=9x4x7 on=base block=oak_planks\", \"door: door side=front\", \"windows: windows every=3\", \"roof: roof style=gable on=walls overhang=1 block=spruce_stairs\"]. Kinds: " + Design.KINDS);
            }
            Design.Cells c = d.cells();
            if (c.isEmpty()) {
                return Tools.now(Job.FAILED + "that gives no blocks");
            }
            keep(d);
            return Tools.now("ok: " + d.name + " is drawn: " + Design.summary(c) + ".\n" + Design.legend(c) + "\n" + Design.view(c, "front") + "\n" + Design.view(c, "top")
                    + "\nOther sides and cuts with view_building. Look whether it is what was meant, change single parts with change, then build.");
        } catch (Design.Wrong w) {
            return Tools.now(Job.FAILED + w.getMessage());
        }
    }

    /** Other blocks for roles or blocks: "wall=oak_planks,stone_bricks=oak_planks"; "all=oak_planks" or only "oak_planks" means the most common block. */
    private static void swap(Design d, String materials) {
        for (String m : materials.split("[,;]")) {
            String[] kv = m.contains("=") ? m.split("=") : new String[] {"all", m};
            if (kv.length != 2 || kv[1].isBlank()) {
                continue;
            }
            String from = Things.clean(kv[0]), to = Things.clean(kv[1]);
            Design.state(to);
            if (from.matches("all|block|blocks|material|everything")) {
                Map<String, Integer> n = new TreeMap<>();
                d.cells().values().forEach(s -> n.merge(Things.id(s), 1, Integer::sum));
                from = n.entrySet().stream().filter(e -> !e.getKey().equals("air")).max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(from);
            }
            String old = from;
            d.materials.put(old, to);
            d.copied.replaceAll(l -> l.replaceFirst(" " + java.util.regex.Pattern.quote(old) + "(?=\\[|$)", " " + to));
            d.parts.replaceAll(l -> l.replaceAll("(block|fill)=" + java.util.regex.Pattern.quote(old) + "(?![a-z_])", "$1=" + to));
        }
    }

    /** The player it is most likely talking with. */
    static ServerPlayer near() {
        ServerPlayer me = Acts.me();
        return Acts.level().players().stream()
                .filter(p -> p != me && !Body.ours(p) && p.closerThan(me, 48))
                .min(java.util.Comparator.comparingDouble(p -> p.distanceToSqr(me)))
                .orElse(null);
    }

    /** The block a player looks at. */
    private static BlockPos looked(ServerPlayer p) {
        if (p == null) {
            return null;
        }
        HitResult h = p.pick(40, 1, false);
        return h instanceof BlockHitResult b && h.getType() == HitResult.Type.BLOCK ? b.getBlockPos() : null;
    }

    private static String towards(BlockPos from, BlockPos to, String otherwise) {
        int x = to.getX() - from.getX(), z = to.getZ() - from.getZ();
        return x == 0 && z == 0 ? otherwise : Math.abs(x) > Math.abs(z) ? x > 0 ? "east" : "west" : z > 0 ? "south" : "north";
    }

    static Job copy(JsonObject a) {
        String name = Things.clean(Tools.text(a, "name", "copy"));
        ServerPlayer p = near();
        for (String k : new String[] {"from", "to"}) {
            if (a.has(k) && Marks.find(Tools.text(a, k, "")) == null) {
                return Tools.now(Marks.unknown(Tools.text(a, k, "")));
            }
        }
        BlockPos one = Marks.arg(a, "from", ""), two = Marks.arg(a, "to", "2");
        BlockPos start = one != null ? one : looked(p);
        if (start == null) {
            return Tools.now(Job.FAILED + "where is it? Give the position of one of its blocks, or let the player look at it");
        }
        if (!start.closerThan(Acts.me().blockPosition(), 60)) {
            return Tools.now(Job.FAILED + "that is too far away to see it; go there first");
        }
        BlockPos from, to;
        Set<BlockPos> whole = null;
        if (two != null) {
            BlockPos[] b = Marks.box(a, start, two);
            from = b[0];
            to = b[1];
            if (BlockPos.betweenClosedStream(from, to).allMatch(q -> Acts.level().getBlockState(q).canBeReplaced() || Guard.natural(Acts.level().getBlockState(q)) && !Guard.byPeople(Acts.level(), q))) {
                Marks.Mark m = a.has("from") ? Marks.find(Tools.text(a, "from", "")) : null, n = a.has("to") ? Marks.find(Tools.text(a, "to", "")) : null;
                String feet = m != null && n != null && !m.feet.isEmpty() && !n.feet.isEmpty() ? "; these marks are blocks the player looked at, they stood at " + m.feet + " and " + n.feet + ": mark both again with these positions" : "";
                return Tools.now(Job.FAILED + "nothing was built between " + Things.at(from) + " and " + Things.at(to) + ", only air and ground" + feet);
            }
            if (a.has("from") || a.has("to")) { // shown by standing beside it: grass around the building is not part of it
                whole = BlockPos.betweenClosedStream(from, to).filter(q -> !Acts.level().getBlockState(q).canBeReplaced()).map(BlockPos::immutable).collect(java.util.stream.Collectors.toSet());
            }
        } else {
            if (Acts.level().getBlockState(start).canBeReplaced()) { // the middle of an arch, or in a doorway
                BlockPos air = start;
                start = BlockPos.betweenClosedStream(air.offset(-7, 0, -7), air.offset(7, 6, 7)).map(BlockPos::immutable)
                        .filter(q -> !Acts.level().getBlockState(q).canBeReplaced() && !Guard.natural(Acts.level().getBlockState(q)))
                        .min(java.util.Comparator.comparingDouble(q -> q.distSqr(air))).orElse(null);
                if (start == null) {
                    return Tools.now(Job.FAILED + "there is only air at " + Things.at(air));
                }
            }
            whole = Builder.whole(start);
            from = whole.stream().reduce(BlockPos::min).orElse(start);
            to = whole.stream().reduce(BlockPos::max).orElse(start);
        }
        if ((long) (to.getX() - from.getX() + 1) * (to.getY() - from.getY() + 1) * (to.getZ() - from.getZ() + 1) > 200_000) {
            return Tools.now(Job.FAILED + "that is too big");
        }
        BlockPos middle = new BlockPos((from.getX() + to.getX()) / 2, from.getY(), (from.getZ() + to.getZ()) / 2);
        BlockPos eye = p == null ? Acts.me().blockPosition() : p.blockPosition();
        String front = towards(eye, middle, "north");
        int wx = to.getX() - from.getX() + 1, wz = to.getZ() - from.getZ() + 1;
        if (Math.max(wx, wz) >= 2 * Math.min(wx, wz)) { // of something long the long side is the front, wherever one stands
            front = wx > wz ? eye.getZ() > middle.getZ() ? "north" : "south" : eye.getX() > middle.getX() ? "west" : "east";
        }
        String turn = Tools.text(a, "turn", front).toLowerCase();
        Set<BlockPos> part = whole;
        Design.Cells c = Builder.read(from, to, turn, q -> part == null || part.contains(q));
        if (c.isEmpty()) {
            return Tools.now(Job.FAILED + "there is nothing to copy");
        }
        if (c.size() > Design.MOST) {
            return Tools.now(Job.FAILED + "that is more than " + Design.MOST + " blocks");
        }
        Map<String, Integer> without = new TreeMap<>();
        for (BlockPos q : BlockPos.betweenClosed(from, to)) {
            BlockState s = Acts.level().getBlockState(q);
            if (!s.getFluidState().isEmpty() && s.getFluidState().isSource()) {
                without.merge(Things.id(s).equals("water") || Things.id(s).equals("lava") ? Things.id(s) : "water in " + Things.id(s), 1, Integer::sum);
            } else if (part == null || part.contains(q)) {
                if (Acts.level().getBlockEntity(q) instanceof net.minecraft.world.Container k && !k.isEmpty()) {
                    without.merge("contents of " + Things.id(s), 1, Integer::sum);
                } else if (Things.id(s).matches(".*_sign")) {
                    without.merge("writing on signs", 1, Integer::sum);
                }
            }
        }
        Design d = new Design();
        d.name = name;
        d.turn = d.stood = turn;
        d.dimension = Guard.dimension(Acts.level());
        d.origin = Things.at(original(c, turn, from, whole));
        c.forEach((q, s) -> d.copied.add(q.getX() + " " + q.getY() + " " + -q.getZ() + " " + Design.text(s)));
        keep(d);
        return Tools.now("ok: remembered as " + name + ", read from " + Things.at(from) + " to " + Things.at(to) + " (leave turn out to have the copy stand like the original): " + Design.summary(c) + ".\n" + Design.legend(c) + "\n" + Design.view(c, "front")
                + (without.isEmpty() ? "" : "\nNot copied, tell the player: " + Things.list(without)) + "\nBuild it elsewhere with build; design with change adds parts, with materials it swaps blocks (oak_planks=spruce_planks).");
    }

    /** The middle of the ground of what was copied, as build understands it. */
    private static BlockPos original(Design.Cells c, String turn, BlockPos from, Set<BlockPos> whole) {
        Set<BlockPos> shape = Builder.place(c, BlockPos.ZERO, turn, false).keySet();
        BlockPos low = shape.stream().reduce(BlockPos::min).orElse(BlockPos.ZERO);
        BlockPos real = from;
        if (whole != null && !whole.isEmpty()) {
            real = whole.stream().reduce(BlockPos::min).orElse(from);
        }
        return real.subtract(low);
    }

    static Job view(JsonObject a) {
        Design d = find(Tools.text(a, "name", ""));
        if (d == null) {
            return Tools.now(Job.FAILED + "there is no design of that name; you have: " + line());
        }
        try {
            Design.Cells c = d.cells();
            String side = Tools.text(a, "side", "").toLowerCase();
            if (side.matches("diff.*|check|compare")) {
                if (d.at.isEmpty()) {
                    return Tools.now(Job.FAILED + "it has not been built yet");
                }
                return Tools.now("ok: not as drawn: " + Builder.differences(Builder.place(c, Things.pos(d.at), d.turn, false), 24));
            }
            StringBuilder out = new StringBuilder("ok: " + Design.summary(c) + "\n" + Design.legend(c) + "\nparts: " + (d.parts.isEmpty() ? "a copy" : String.join(" | ", d.parts)));
            for (String s : side.isEmpty() ? new String[] {"front", "right", "top"} : side.split("[,;]")) {
                out.append('\n').append(Design.view(c, s.trim()));
            }
            return Tools.now(out.toString());
        } catch (Design.Wrong w) {
            return Tools.now(Job.FAILED + w.getMessage());
        }
    }

    /** How often it is turned to the right by a quarter, seen from above: "right", "left", "around", 90, 180, 270. */
    private static int quarters(String turn) {
        return switch (turn.replaceAll("[^a-z0-9-]", "")) {
            case "right", "90", "clockwise", "90right" -> 1;
            case "around", "180", "back", "opposite" -> 2;
            case "left", "270", "-90", "counterclockwise", "90left" -> 3;
            default -> 0;
        };
    }

    static Design.Cells cells(Design d) {
        return d.cells();
    }

    /** A mark, a named place, a building of its own, or "x y z"; null if there is none. */
    static BlockPos where(String name) {
        Marks.Mark m = Marks.find(name);
        if (m != null) {
            return Things.pos(m.at);
        }
        Design d = find(name);
        if (d != null && !d.at.isEmpty() && d.dimension.equals(Guard.dimension(Acts.level()))) {
            return Things.pos(d.at);
        }
        return Settings.world.places().entrySet().stream()
                .filter(e -> Things.clean(e.getKey()).equals(Things.clean(name.equalsIgnoreCase("home") && !Multa.cur.is.home.isEmpty() ? Settings.name(Multa.cur.is.home) : name)))
                .filter(e -> e.getValue().dimension.equals(Guard.dimension(Acts.level())))
                .map(e -> new BlockPos(e.getValue().x, e.getValue().y, e.getValue().z)).findFirst().orElse(null);
    }

    /** How many blocks it reaches from its middle in this direction. */
    private static int reach(Set<BlockPos> plan, Direction d) {
        return plan.stream().mapToInt(p -> p.getX() * d.getStepX() + p.getZ() * d.getStepZ()).max().orElse(0);
    }

    private static Set<BlockPos> around(Design d, String turn) {
        return Builder.place(d.cells(), BlockPos.ZERO, turn, false).keySet();
    }

    /** From where a place is told in words: the spot, which way is forward, and the building that stands there, if one does. */
    private record From(BlockPos at, Direction ahead, Set<BlockPos> stands, boolean building) {}

    private static From from(String word, Design d) {
        Marks.Stand s = Marks.last();
        Direction ahead = s == null ? Acts.me().getDirection() : Direction.byName(s.facing());
        BlockPos me = s == null ? Acts.me().blockPosition() : s.feet();
        Set<BlockPos> point = Set.of(BlockPos.ZERO);
        String w = Things.clean(word);
        if (w.isEmpty() || w.matches("me|player|here|you") || w.equals(Things.clean(Multa.cur.partner))) {
            return new From(me, ahead, point, false);
        }
        if (w.matches("original|the_original|it")) {
            return d.origin.isEmpty() || !d.dimension.isEmpty() && !d.dimension.equals(Guard.dimension(Acts.level())) ? null
                    : new From(Things.pos(d.origin), Direction.byName(d.stood), around(d, d.stood), true);
        }
        Design o = find(word);
        if (o != null && !o.at.isEmpty() && o.dimension.equals(Guard.dimension(Acts.level()))) {
            return new From(Things.pos(o.at), Direction.byName(o.turn), around(o, o.turn), true);
        }
        BlockPos p = where(word);
        return p == null ? null : new From(p, ahead, point, false);
    }

    private static BlockPos moved(BlockPos at, From f, Set<BlockPos> plan, Direction way, int n, boolean free) {
        Direction d = n < 0 ? way.getOpposite() : way;
        int far = Math.abs(n) + (free ? reach(f.stands, d) + 1 + reach(plan, d.getOpposite()) : 0);
        return at.relative(d, far);
    }

    static Job build(JsonObject a) {
        try {
            String shape = Things.clean(Tools.text(a, "shape", "")), name = Things.clean(Tools.text(a, "name", ""));
            Design d = name.isEmpty() ? null : find(name);
            boolean corner = false;
            if (d == null) {
                if (shape.isEmpty()) {
                    return Tools.now(Job.FAILED + (name.isEmpty() ? "name a design or a shape" : "there is no design called " + name + "; you have: " + line() + ". Draw it first with design, or give a shape"));
                }
                d = new Design();
                d.name = name.isEmpty() ? shape : name;
                int w = Tools.number(a, "width", 0, 0, 64), h = Tools.number(a, "height", 0, 0, 64), z = Tools.number(a, "depth", 0, 0, 64), r = Tools.number(a, "radius", 0, 0, 31);
                String size = r > 0 ? " radius=" + r + (h > 0 ? " height=" + h : "") : " size=" + Math.max(1, w) + "x" + h + "x" + (z > 0 ? z : shape.matches("arch|line|pillar|wall") ? 1 : Math.max(1, w));
                d.parts.add(shape + size + " block=" + Things.clean(Tools.text(a, "item", "cobblestone")) + (a.has("hollow") ? " hollow=" + a.get("hollow").getAsString() : ""));
                corner = a.has("x") && shape.matches("box|walls|house|floor|wall|pillar");
            }
            swap(d, Tools.text(a, "materials", name.isEmpty() || !shape.isEmpty() && find(name) == null ? "" : Things.clean(Tools.text(a, "item", ""))));
            Design.Cells c = d.cells();
            if (c.isEmpty()) {
                return Tools.now(Job.FAILED + "that gives no blocks");
            }
            String here = Guard.dimension(Acts.level());
            Marks.Mark mark = a.has("at") ? Marks.find(Tools.text(a, "at", "")) : null;
            if (a.has("at") && mark == null) {
                return Tools.now(Marks.unknown(Tools.text(a, "at", "")));
            }
            boolean told = a.has("from") || a.has("forward") || a.has("right") || a.has("up") || a.has("x") || a.has("at");
            if ((d.at.isEmpty() || told) && !Tools.text(a, "again", "").equals("true")) {
                if (Village.join(d, here)) { // somebody is building exactly this: the same place then, whatever was said
                    for (String k : List.of("from", "forward", "right", "up", "turn", "mirror", "x", "y", "z", "at")) {
                        a.remove(k);
                    }
                    mark = null;
                    c = d.cells();
                } else if (!told) {
                    Job wait = Village.waits(d, a);
                    if (wait != null) {
                        return wait;
                    }
                }
            }
            boolean words = a.has("from") || a.has("forward") || a.has("right") || a.has("up");
            if (a.has("mirror")) {
                d.mirror = Tools.text(a, "mirror", "").equalsIgnoreCase("true");
                c = d.cells();
            }
            From base = words ? from(Tools.text(a, "from", ""), d) : null;
            if (words && base == null) {
                return Tools.now(Job.FAILED + "I do not know where \"" + Tools.text(a, "from", "") + "\" is; from can be me, original (for a copy), a mark, a named place, a building that stands (" + line() + ") or \"x y z\"");
            }
            boolean known = !words && mark == null && !a.has("x") && !d.at.isEmpty() && d.dimension.equals(here) && Things.pos(d.at).closerThan(Acts.me().blockPosition(), 300) && !Tools.text(a, "again", "").equals("true");
            ServerPlayer p = near();
            BlockPos at;
            Design.Box b = Design.bounds(c);
            String turn = Tools.text(a, "turn", "").toLowerCase();
            int quarter = quarters(turn);
            if (known) { // goes on, or mends it
                at = Things.pos(d.at);
                turn = d.turn;
            } else {
                BlockPos from = p == null ? Acts.me().blockPosition() : p.blockPosition();
                if (base != null) {
                    if (!turn.matches("north|south|east|west")) {
                        turn = !d.copied.isEmpty() && d.turn != null ? d.stood.isEmpty() ? d.turn : d.stood : base.ahead.getSerializedName();
                        for (int i = 0; i < quarter; i++) {
                            turn = Direction.byName(turn).getClockWise().getSerializedName();
                        }
                        quarter = 0;
                    }
                    int ahead = Tools.number(a, "forward", 0, -200, 200), right = Tools.number(a, "right", 0, -200, 200);
                    Set<BlockPos> plan = around(d, turn);
                    at = moved(base.at, base, plan, base.ahead, ahead, ahead != 0);
                    at = moved(at, base, plan, base.ahead.getClockWise(), right, ahead == 0 && right != 0);
                    at = a.has("up") ? at.above(Tools.number(a, "up", 0, -200, 200)) : at.atY(ground(at.getX(), base.at.getY(), at.getZ()));
                } else if (Life.active() && mark == null && !a.has("x")) { // nobody shows it a place
                    int most = Math.max(b.w(), b.d());
                    at = Life.site(most, most);
                    if (at == null) {
                        return Tools.now(Job.FAILED + "there is no free and fairly level ground of " + most + " by " + most + " within 48 blocks of my place; say where with from, forward, right, or draw it smaller");
                    }
                    from = Life.base();
                } else if (mark != null) {
                    at = Things.pos(mark.at);
                    if (!mark.stood && !Acts.level().getBlockState(at).canBeReplaced()) { // a block they looked at: on top of it
                        at = at.above();
                    }
                } else if (a.has("x") && a.has("z")) {
                    int x = a.get("x").getAsInt(), z = a.get("z").getAsInt();
                    at = new BlockPos(x, a.has("y") ? a.get("y").getAsInt() : ground(x, from.getY(), z), z);
                } else {
                    BlockPos seen = looked(p);
                    if (seen != null && !seen.closerThan(from, 3)) {
                        at = seen.above();
                    } else if (p == null && Life.site(from, Math.max(b.w(), b.d()), Math.max(b.w(), b.d())) == null) {
                        return Tools.now(Job.FAILED + "there is no free, dry and fairly level ground of " + b.w() + " by " + b.d() + " within 48 blocks; go somewhere else first, make ground with level_ground, or say where with x, y, z");
                    } else if (p == null && Life.site(from, Math.max(b.w(), b.d()), Math.max(b.w(), b.d())) instanceof BlockPos level) { // nobody is there to show a place: level, dry ground
                        at = level;
                    } else {
                        Direction ahead = (p == null ? Acts.me() : p).getDirection();
                        BlockPos q = from.relative(ahead, 3 + Math.max(b.w(), b.d()) / 2);
                        at = q.atY(ground(q.getX(), from.getY(), q.getZ()));
                    }
                }
                if (!turn.matches("north|south|east|west") && !d.copied.isEmpty() && d.turn != null) { // a copy stands like the original
                    turn = d.turn;
                }
                if (!turn.matches("north|south|east|west")) {
                    turn = corner ? "north" : towards(from, at, "north");
                }
                for (int i = 0; i < quarter; i++) {
                    turn = Direction.byName(turn).getClockWise().getSerializedName();
                }
            }
            Map<BlockPos, BlockState> plan = Builder.place(c, at, turn, corner);
            if (!a.has("up") && !Tools.text(a, "foundation", "").equalsIgnoreCase("false")) {
                Land.footing(plan);
            }
            Builder.outline(plan);
            Map<String, Integer> need = Builder.material(plan), missing = new TreeMap<>();
            need.forEach((i, n) -> {
                if (Acts.have(i) < n) {
                    missing.put(i, n - Acts.have(i));
                }
            });
            if (need.isEmpty() && plan.entrySet().stream().allMatch(e -> Design.same(e.getValue(), Acts.level().getBlockState(e.getKey())))) {
                return Tools.now("ok: it stands there already, exactly as drawn");
            }
            boolean allowed = Tools.text(a, "asked", "").equalsIgnoreCase("true");
            String facts = d.name + ": " + b.w() + " wide, " + b.h() + " high, " + b.d() + " deep, the middle of the ground at " + Things.at(at) + ", front towards " + Direction.byName(turn).getOpposite().getSerializedName()
                    + "; needs " + (need.isEmpty() ? "nothing" : Things.list(need)) + (missing.isEmpty() ? ", all in the bag" : "; not in the bag: " + Things.list(missing));
            Village.joining = d.name + " at " + Things.at(at) + " " + turn;
            List<String> foreign = allowed ? List.of() : Builder.foreign(plan);
            Village.joining = "";
            if (!foreign.isEmpty()) {
                return Tools.now(Job.FAILED + "something is in the way that is not mine to break: " + String.join(", ", foreign) + ". " + facts + ". Choose another place, or ask the player; if the player wants it gone, call again with asked=true");
            }
            if (Tools.text(a, "show", "").equalsIgnoreCase("true")) {
                return shown(plan, "ok: shown with lights for half a minute, nothing is built yet. " + facts + ". Ask the player whether it is right like this; then call build again with x, y, z and turn=" + turn);
            }
            if (d.parts.isEmpty() || !name.isEmpty()) {
                d.at = Things.at(at);
                d.turn = turn;
                d.dimension = here;
                keep(d);
            } else {
                d.name = shape;
                d.at = Things.at(corner ? Builder.middle(c, at, turn) : at); // so that it is found again, to go on or to mend it
                d.turn = turn;
                d.dimension = here;
                keep(d);
            }
            Village.begins(d);
            return new Builder(d, plan, !Tools.text(a, "gather", "").equalsIgnoreCase("false"), allowed);
        } catch (Design.Wrong w) {
            return Tools.now(Job.FAILED + w.getMessage());
        }
    }

    private static Job shown(Map<BlockPos, BlockState> plan, String text) {
        plan.keySet().stream().reduce(BlockPos::min).ifPresent(low -> Multa.cur.glow.box(low, plan.keySet().stream().reduce(BlockPos::max).orElse(low), 30));
        return Tools.now(text);
    }
}
