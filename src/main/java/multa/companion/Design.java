package multa.companion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * A drawing of a building. The model names parts ("walls size=9x4x7 block=wall"), the code works out every block.
 * Seen from the front: x goes to the right, y up, z away from the viewer; 0 0 0 is the lowest corner in front on the left.
 */
final class Design {
    // saved
    String name = "";
    /** Each like "roof: roof style=gable size=11x5x9 block=oak_stairs on=walls". */
    List<String> parts = new ArrayList<>();
    /** Roles like wall or frame, and the block that plays them. */
    Map<String, String> materials = new TreeMap<>();
    /** Of a copy: every block as "x y z state", in the same directions. */
    List<String> copied = new ArrayList<>();

    /** The place where it was built last, to compare and to go on. */
    String dimension = "", at = "", turn = "north";
    /** Of a copy: where the original stands and how one looks at it. */
    String origin = "", stood = "";
    /** A road or level ground: laid on from what holds already, not layer after layer. */
    boolean land;
    /** Left and right changed over. */
    boolean mirror;

    static final int MOST = 12000;

    /** The blocks, with z already turned into the world of somebody who looks north; air means: must be empty. */
    static final class Cells extends LinkedHashMap<BlockPos, BlockState> {}

    record Box(int x, int y, int z, int w, int h, int d) {}

    static final class Wrong extends RuntimeException {
        Wrong(String why) {
            super(why);
        }
    }

    // ---- blocks as text

    static BlockState state(String text) {
        int i = text.indexOf('[');
        String id = Things.clean(i < 0 ? text : text.substring(0, i));
        if (id.matches("air|empty|nothing")) {
            return Blocks.AIR.defaultBlockState();
        }
        Identifier key = Identifier.tryParse(Things.full(id));
        Block b = key == null || !BuiltInRegistries.BLOCK.containsKey(key) ? null : BuiltInRegistries.BLOCK.getValue(key);
        if (b == null || b == Blocks.AIR) {
            throw new Wrong("there is no block called " + id);
        }
        BlockState s = b.defaultBlockState();
        if (i >= 0) {
            for (String p : text.substring(i + 1).replace("]", "").split(",")) {
                String[] kv = p.split("=");
                Property<?> prop = kv.length == 2 ? b.getStateDefinition().getProperty(kv[0].trim()) : null;
                if (prop != null) {
                    s = with(s, prop, kv[1].trim());
                }
            }
        }
        return s;
    }

    private static <T extends Comparable<T>> BlockState with(BlockState s, Property<T> p, String value) {
        return p.getValue(value).map(v -> s.setValue(p, v)).orElse(s);
    }

    private static <T extends Comparable<T>> String value(BlockState s, Property<T> p) {
        return p.getName(s.getValue(p));
    }

    static String text(BlockState s) {
        List<String> out = new ArrayList<>();
        for (Property<?> p : s.getProperties()) {
            if (!value(s, p).equals(value(s.getBlock().defaultBlockState(), p))) {
                out.add(p.getName() + "=" + value(s, p));
            }
        }
        return Things.id(s) + (out.isEmpty() ? "" : "[" + String.join(",", out) + "]");
    }

    static BlockState turned(BlockState s, String property, String value) {
        Property<?> p = s.getBlock().getStateDefinition().getProperty(property);
        return p == null ? s : with(s, p, value);
    }

    /** What a neighbour, water or redstone changes by itself does not count as different. */
    static boolean same(BlockState want, BlockState there) {
        if (want.isAir()) {
            return there.isAir() || there.is(Blocks.NETHER_PORTAL) || there.canBeReplaced() && there.getFluidState().isEmpty();
        }
        if (want.is(Blocks.DIRT) && there.is(Blocks.GRASS_BLOCK)) { // it grows over
            return true;
        }
        if (want.is(Blocks.TORCH) && there.is(Blocks.WALL_TORCH)) {
            return true;
        }
        if (want.getBlock() != there.getBlock()) {
            return false;
        }
        for (Property<?> p : want.getProperties()) {
            if (p.getName().matches("facing|half|axis|type|hinge|part|face|rotation") && !value(want, p).equals(value(there, p))) {
                return false;
            }
        }
        return true;
    }

    // ---- parts

    private static final class Part {
        String name = "", kind = "";
        final Map<String, String> with = new HashMap<>();

        String get(String key, String otherwise) {
            return with.getOrDefault(key, otherwise);
        }

        int number(String key, int otherwise) {
            try {
                return with.containsKey(key) ? (int) Math.round(Double.parseDouble(with.get(key))) : otherwise;
            } catch (NumberFormatException e) {
                throw new Wrong(key + "=" + with.get(key) + " is not a number");
            }
        }

        boolean yes(String key) {
            return get(key, "no").matches("yes|true|1");
        }
    }

    private static Part parse(String text) {
        Part p = new Part();
        String t = text.trim().toLowerCase().replaceAll("\\s*=\\s*", "=").replaceAll("(?<=\\d)\\s*[x×]\\s*(?=\\d)", "x").replaceAll("(?<=\\d)\\s*,\\s*(?=-?\\d)", ",");
        int i = t.indexOf(':');
        if (i > 0 && !t.substring(0, i).contains("=") && !t.substring(0, i).contains("[")) {
            p.name = t.substring(0, i).trim().replace(' ', '_');
            t = t.substring(i + 1).trim();
        }
        for (String w : t.split("\\s+")) {
            int e = w.indexOf('=');
            if (e > 0) {
                p.with.put(w.substring(0, e), w.substring(e + 1));
            } else if (p.kind.isEmpty()) {
                p.kind = w;
            }
        }
        if (p.name.isEmpty()) {
            p.name = p.kind;
        }
        return p;
    }

    static String nameOf(String part) {
        return parse(part).name;
    }

    private static int[] three(String s, int[] otherwise) {
        if (s == null) {
            return otherwise;
        }
        String[] n = s.split("[x,;]");
        int[] out = otherwise.clone();
        try {
            for (int i = 0; i < Math.min(3, n.length); i++) {
                out[i] = Integer.parseInt(n[i].trim());
            }
        } catch (NumberFormatException e) {
            throw new Wrong("\"" + s + "\" should be three numbers like 9x4x7");
        }
        return out;
    }

    private BlockState block(Part p, String otherwise) {
        String b = p.get("block", otherwise);
        return state(materials.getOrDefault(b, materials.containsKey("wall") && b.equals(otherwise) && !p.with.containsKey("block") ? materials.get("wall") : b));
    }

    private static void set(Cells c, int x, int y, int z, BlockState s) {
        c.put(new BlockPos(x, y, -z), s);
        if (c.size() > MOST) {
            throw new Wrong("that is more than " + MOST + " blocks");
        }
    }

    /** Front is towards the viewer. */
    private static String facing(String side) {
        return switch (side) {
            case "back" -> "north";
            case "left" -> "west";
            case "right" -> "east";
            default -> "south";
        };
    }

    Cells cells() {
        Cells c = new Cells();
        for (String s : copied) {
            String[] n = s.split(" ", 4);
            c.put(new BlockPos(Integer.parseInt(n[0]), Integer.parseInt(n[1]), -Integer.parseInt(n[2])), state(n[3]));
        }
        Map<String, Box> boxes = new HashMap<>();
        if (!copied.isEmpty()) {
            boxes.put("copy", bounds(c));
        }
        Box walls = null;
        for (String text : parts) {
            Part p = parse(text);
            try {
                Box b = draw(p, c, boxes, walls);
                boxes.put(p.name, b);
                walls = p.kind.matches("walls|house|box|cylinder") ? b : walls;
            } catch (Wrong w) {
                throw new Wrong("part \"" + text + "\": " + w.getMessage());
            }
        }
        if (mirror) {
            Box b = bounds(c);
            Cells m = new Cells();
            c.forEach((p, s) -> m.put(new BlockPos(2 * b.x + b.w - 1 - p.getX(), p.getY(), p.getZ()), s.mirror(net.minecraft.world.level.block.Mirror.FRONT_BACK)));
            return m;
        }
        return c;
    }

    static Box bounds(Cells c) {
        int x0 = 999, y0 = 999, z0 = 999, x1 = -999, y1 = -999, z1 = -999;
        for (var e : c.entrySet()) {
            BlockPos p = e.getKey();
            x0 = Math.min(x0, p.getX());
            x1 = Math.max(x1, p.getX());
            y0 = Math.min(y0, p.getY());
            y1 = Math.max(y1, p.getY());
            z0 = Math.min(z0, -p.getZ());
            z1 = Math.max(z1, -p.getZ());
        }
        return c.isEmpty() ? new Box(0, 0, 0, 0, 0, 0) : new Box(x0, y0, z0, x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1);
    }

    private Box draw(Part p, Cells c, Map<String, Box> boxes, Box walls) {
        int r = p.number("radius", 0);
        int[] size = three(p.with.get("size"), r > 0 ? new int[] {2 * r + 1, p.kind.matches("arch|dome") ? r + 1 : 2 * r + 1, p.kind.equals("arch") ? 1 : 2 * r + 1} : new int[] {p.number("width", 5), p.number("height", 0), p.number("depth", 0)});
        int w = size[0], h = size[1], d = size[2];
        Box on = p.with.containsKey("on") ? boxes.get(p.get("on", "")) : null, of = p.with.containsKey("of") ? boxes.get(p.get("of", "")) : null;
        if (p.with.containsKey("on") && on == null || p.with.containsKey("of") && of == null) {
            throw new Wrong("there is no earlier part called " + p.get("on", p.get("of", "")) + "; there are " + String.join(", ", boxes.keySet()));
        }
        boolean fitted = on != null && !p.with.containsKey("size") && !p.with.containsKey("width") && r == 0;
        int over = p.number("overhang", 0);
        if (fitted) {
            w = on.w + 2 * over;
            d = on.d + 2 * over;
        }
        BlockState b;
        switch (p.kind) {
            case "door", "window", "windows" -> {
                Box in = p.with.containsKey("in") ? boxes.get(p.get("in", "")) : of != null ? of : walls;
                if (in == null) {
                    throw new Wrong("it needs walls first");
                }
                opening(p, c, in);
                return in;
            }
            case "pyramid" -> {
                h = h > 0 ? h : p.number("height", (w + 1) / 2);
                d = d > 0 ? d : w;
            }
            case "dome" -> h = r > 0 ? r + 1 : h > 0 ? h : (w + 1) / 2;
            case "arch" -> {
                h = h > 0 ? h : (w + 1) / 2 + 1;
                d = d > 0 ? d : 1;
            }
            case "cylinder", "cone", "tower" -> h = p.number("height", r > 0 && !p.with.containsKey("size") ? 5 : h > 0 ? h : 5);
            case "sphere", "ball" -> {
                h = h > 0 ? h : w;
                d = d > 0 ? d : w;
            }
            case "roof" -> {
                boolean along = w >= d;
                int span = along ? d : w;
                h = p.get("style", "gable").equals("flat") ? 1 : (span + 1) / 2;
            }
            case "stairs" -> h = h > 0 ? h : 4;
            case "drawing" -> { // rows of letters: seen from the front, or from above and then so many layers high
                String[] rows = rows(p);
                boolean front = p.get("view", "top").equals("front");
                w = java.util.Arrays.stream(rows).mapToInt(String::length).max().orElse(1);
                h = front ? rows.length : Math.max(1, p.number("height", h));
                d = front ? Math.max(1, p.number("depth", 1)) : rows.length;
            }
            default -> {
                h = h > 0 ? h : 1;
                d = d > 0 ? d : 1;
            }
        }
        d = d > 0 ? d : p.kind.matches("dome|cylinder|cone|tower|pyramid") ? w : 1;
        if (w < 1 || w > 64 || h > 64 || d > 64) {
            throw new Wrong("each side must be between 1 and 64");
        }
        int x, y, z;
        if (p.with.containsKey("at")) {
            int[] at = three(p.with.get("at"), new int[] {0, 0, 0});
            x = at[0] + (of != null ? of.x : 0);
            y = at[1] + (of != null ? of.y : 0);
            z = at[2] + (of != null ? of.z : 0);
            if (on != null) {
                x += on.x;
                y += on.y + on.h;
                z += on.z;
            }
        } else if (on != null) {
            x = on.x + Math.floorDiv(on.w - w, 2);
            y = on.y + on.h;
            z = on.z + Math.floorDiv(on.d - d, 2);
        } else {
            x = z = 0;
            y = 0;
        }
        boolean hollow = p.yes("hollow");
        int thick = Math.max(1, p.number("thick", 1));
        b = p.kind.matches("air|cut|empty") ? Blocks.AIR.defaultBlockState() : block(p, p.kind.equals("roof") ? "oak_stairs" : "cobblestone");
        double cx = (w - 1) / 2.0, cz = (d - 1) / 2.0, rx = w / 2.0, rz = d / 2.0;
        switch (p.kind) {
            case "box", "floor", "wall", "platform", "line", "pillar", "beam", "ceiling", "air", "cut", "empty" -> {
                for (int i = 0; i < w; i++) {
                    for (int j = 0; j < h; j++) {
                        for (int k = 0; k < d; k++) {
                            boolean edge = i < thick || j < thick || k < thick || i >= w - thick || j >= h - thick || k >= d - thick;
                            if (!hollow || edge) {
                                set(c, x + i, y + j, z + k, b);
                            }
                        }
                    }
                }
            }
            case "walls" -> {
                for (int i = 0; i < w; i++) {
                    for (int k = 0; k < d; k++) {
                        if (i < thick || k < thick || i >= w - thick || k >= d - thick) {
                            for (int j = 0; j < h; j++) {
                                set(c, x + i, y + j, z + k, b);
                            }
                        }
                    }
                }
            }
            case "house" -> {
                int high = Math.max(3, h);
                for (int i = 0; i < w; i++) {
                    for (int k = 0; k < d; k++) {
                        for (int j = 0; j < high; j++) {
                            boolean edge = i == 0 || k == 0 || i == w - 1 || k == d - 1;
                            if ((edge || j == high - 1) && !(i == w / 2 && k == 0 && j < 2)) {
                                set(c, x + i, y + j, z + k, b);
                            }
                        }
                    }
                }
                h = high;
            }
            case "drawing" -> {
                String[] rows = rows(p);
                boolean front = p.get("view", "top").equals("front");
                Map<Character, BlockState> key = new HashMap<>();
                for (String k : p.get("key", "").split("[,;](?=.[:=])")) {
                    if (k.length() > 2) {
                        String of1 = k.substring(2);
                        key.put(k.charAt(0), of1.matches("air|empty") ? Blocks.AIR.defaultBlockState() : state(materials.getOrDefault(of1, of1)));
                    }
                }
                key.putIfAbsent('-', Blocks.AIR.defaultBlockState());
                for (int r1 = 0; r1 < rows.length; r1++) {
                    for (int i = 0; i < rows[r1].length(); i++) {
                        char l = rows[r1].charAt(i);
                        if (l == '.' || l == '_') {
                            continue;
                        }
                        BlockState s = key.get(l);
                        if (s == null) {
                            throw new Wrong("the letter " + l + " is not in key; write key=" + l + ":stone_bricks");
                        }
                        for (int k = 0; k < (front ? d : h); k++) {
                            set(c, x + i, front ? y + h - 1 - r1 : y + k, front ? z + k : z + d - 1 - r1, s);
                        }
                    }
                }
            }
            case "battlements" -> { // every second block along the edge, as on a castle
                for (int i = 0; i < w; i++) {
                    for (int k = 0; k < d; k++) {
                        boolean edge = i == 0 || k == 0 || i == w - 1 || k == d - 1, corner = (i == 0 || i == w - 1) && (k == 0 || k == d - 1);
                        if (edge && (corner || (i == 0 || i == w - 1 ? k : i) % 2 == 0)) {
                            for (int j = 0; j < h; j++) {
                                set(c, x + i, y + j, z + k, b);
                            }
                        }
                    }
                }
            }
            case "corners", "pillars", "posts" -> {
                for (int j = 0; j < h; j++) {
                    for (int i : new int[] {0, w - 1}) {
                        for (int k : new int[] {0, d - 1}) {
                            set(c, x + i, y + j, z + k, b);
                        }
                    }
                }
            }
            case "sphere", "ball", "dome" -> {
                boolean dome = p.kind.equals("dome");
                boolean shell = p.with.containsKey("hollow") ? hollow : true;
                double ry = dome ? h : h / 2.0, cy = dome ? 0 : (h - 1) / 2.0;
                for (int i = 0; i < w; i++) {
                    for (int j = 0; j < h; j++) {
                        for (int k = 0; k < d; k++) {
                            if (inside(i - cx, j - cy, k - cz, rx, ry, rz)
                                    && (!shell || !inside(i - cx, j - cy, k - cz, rx - thick, ry - thick, rz - thick))) {
                                set(c, x + i, y + j, z + k, b);
                            }
                        }
                    }
                }
            }
            case "cylinder", "tower", "cone" -> {
                boolean cone = p.kind.equals("cone");
                boolean shell = p.with.containsKey("hollow") ? hollow : p.kind.equals("tower");
                for (int j = 0; j < h; j++) {
                    double f = cone ? 1 - (double) j / h : 1;
                    for (int i = 0; i < w; i++) {
                        for (int k = 0; k < d; k++) {
                            if (inside(i - cx, 0, k - cz, rx * f, 1, rz * f)
                                    && (!shell || !inside(i - cx, 0, k - cz, rx * f - thick, 1, rz * f - thick))) {
                                set(c, x + i, y + j, z + k, b);
                            }
                        }
                    }
                }
            }
            case "pyramid" -> {
                for (int j = 0; j < h; j++) {
                    for (int i = j; i < w - j; i++) {
                        for (int k = j; k < d - j; k++) {
                            if (!hollow || i == j || k == j || i == w - 1 - j || k == d - 1 - j) {
                                set(c, x + i, y + j, z + k, b);
                            }
                        }
                    }
                }
            }
            case "arch" -> { // a half round opening with posts under it when it is higher than half its width
                double in = w / 2.0 - thick, top = h - thick;
                double curve = Math.min(top, in);
                for (int i = 0; i < w; i++) {
                    for (int j = 0; j < h; j++) {
                        double up = j + 0.5 - (top - curve), side = i - cx;
                        boolean open = Math.abs(side) < in && (up <= 0 || side * side / (in * in) + up * up / (curve * curve) < 1);
                        double outer = w / 2.0, oc = Math.min(h, outer), ou = j + 0.5 - (h - oc);
                        boolean body = ou <= 0 || side * side / (outer * outer) + ou * ou / (oc * oc) <= 1.02;
                        if (body && !open) {
                            for (int k = 0; k < d; k++) {
                                set(c, x + i, y + j, z + k, b);
                            }
                        }
                    }
                }
            }
            case "stairs" -> {
                for (int j = 0; j < h; j++) {
                    for (int i = 0; i < w; i++) {
                        set(c, x + i, y + j, z + j, turned(b, "facing", "north"));
                    }
                }
                d = h;
            }
            case "roof" -> roof(p, c, new Box(x, y, z, w, h, d), b);
            default -> throw new Wrong("I do not know the kind \"" + p.kind + "\"; there are " + KINDS);
        }
        return new Box(x, y, z, w, h, d);
    }

    static final String KINDS =
            "box, floor, wall, walls (four sides, open above), corners (four posts), pillar, line, sphere, dome, cylinder, tower (hollow cylinder), cone, pyramid, arch (complete with its posts, needs no other part; width x height x depth), stairs, roof (style=gable, pyramid or flat), door, windows, air (cuts out), battlements (every second block along the edge, on=walls), drawing (any shape in letters: view=front rows=aaaa/abba/aaaa key=a:stone_bricks,b:glass depth=1, rows from top to bottom; or view=top height=3, the first row is the back; . leaves out, - is air)";

    private static String[] rows(Part p) {
        String r = p.get("rows", "");
        if (r.isEmpty()) {
            throw new Wrong("a drawing needs rows=ab/ba and key=a:stone_bricks,b:glass");
        }
        return r.split("[/|]");
    }

    private static boolean inside(double x, double y, double z, double rx, double ry, double rz) {
        return rx > 0 && ry > 0 && rz > 0 && x * x / (rx * rx) + y * y / (ry * ry) + z * z / (rz * rz) <= 1;
    }

    private void roof(Part p, Cells c, Box a, BlockState b) {
        String style = p.get("style", "gable");
        boolean stairs = b.getBlock().getStateDefinition().getProperty("facing") != null && b.getBlock().getStateDefinition().getProperty("half") != null;
        BlockState fill = p.with.containsKey("fill") ? state(materials.getOrDefault(p.get("fill", ""), p.get("fill", ""))) : stairs ? solid(b) : b;
        for (int j = 0; j < a.h; j++) {
            for (int i = 0; i < a.w; i++) {
                for (int k = 0; k < a.d; k++) {
                    if (style.equals("flat")) {
                        set(c, a.x + i, a.y, a.z + k, stairs ? fill : b);
                        continue;
                    }
                    int left = i, right = a.w - 1 - i, front = k, back = a.d - 1 - k;
                    boolean along = a.w >= a.d; // the ridge runs along the longer side
                    int depth = style.equals("pyramid") || style.equals("hip") ? Math.min(Math.min(left, right), Math.min(front, back)) : along ? Math.min(front, back) : Math.min(left, right);
                    if (depth != j) {
                        int over = p.number("overhang", 0);
                        boolean end = along ? i == over || i == a.w - 1 - over : k == over || k == a.d - 1 - over;
                        if (!style.matches("pyramid|hip") && depth > j && end) { // the triangle at both ends
                            set(c, a.x + i, a.y + j, a.z + k, fill);
                        }
                        continue;
                    }
                    boolean ridge = style.matches("pyramid|hip") ? Math.max(Math.min(left, right), Math.min(front, back)) == j && left == right && front == back : along ? front == back : left == right;
                    if (!stairs || ridge) {
                        set(c, a.x + i, a.y + j, a.z + k, stairs ? fill : b);
                        continue;
                    }
                    int least = along || style.matches("pyramid|hip") ? Math.min(front, back) : 99, sides = !along || style.matches("pyramid|hip") ? Math.min(left, right) : 99;
                    // a stair looks to its high side, so inwards
                    String face = least <= sides ? front < back ? "north" : "south" : left < right ? "east" : "west";
                    set(c, a.x + i, a.y + j, a.z + k, turned(b, "facing", face));
                }
            }
        }
    }

    /** The full block that goes with these stairs. */
    private static BlockState solid(BlockState stairs) {
        String id = Things.id(stairs).replaceFirst("_stairs$", "");
        for (String s : List.of(id + "_planks", id, id + "s", id + "_block")) {
            Identifier key = Identifier.tryParse(Things.full(s));
            if (key != null && BuiltInRegistries.BLOCK.containsKey(key)) {
                return BuiltInRegistries.BLOCK.getValue(key).defaultBlockState();
            }
        }
        return stairs;
    }

    private void opening(Part p, Cells c, Box in) {
        boolean door = p.kind.equals("door");
        String wish = p.get("side", door ? "front" : "all");
        int[] size = three(p.with.get("size"), door ? new int[] {1, 2, 1} : new int[] {1, 1, 1});
        int up = p.number("up", door ? 0 : Math.min(in.h - 1, 1)), every = p.number("every", 3);
        BlockState b = door ? p.with.containsKey("block") ? block(p, "oak_door") : Blocks.AIR.defaultBlockState() : block2(p, "glass_pane");
        for (String side : wish.equals("all") ? List.of("front", "back", "left", "right") : List.of(wish.split(","))) {
            boolean flat = side.matches("front|back");
            int length = flat ? in.w : in.d;
            List<Integer> starts = new ArrayList<>();
            if (door || p.kind.equals("window")) {
                starts.add(p.with.containsKey("offset") ? p.number("offset", 0) : (length - size[0]) / 2);
            } else {
                int room = length - 4, n = Math.max(room >= size[0] ? 1 : 0, (room + every - size[0]) / every), used = n * size[0] + (n - 1) * (every - size[0]);
                for (int i = 0; i < n; i++) {
                    starts.add((length - used) / 2 + i * every);
                }
            }
            for (int s : starts) {
                for (int i = s; i < s + size[0]; i++) {
                    for (int j = 0; j < size[1]; j++) {
                        int x = flat ? in.x + i : side.equals("left") ? in.x : in.x + in.w - 1;
                        int z = !flat ? in.z + i : side.equals("front") ? in.z : in.z + in.d - 1;
                        BlockPos q = new BlockPos(x, in.y + up + j, -z);
                        BlockState old = c.get(q);
                        if (!door && old != null && Things.id(old).matches("air|.*_door")) {
                            continue; // a window is not cut into the door
                        }
                        BlockState n = b;
                        if (Things.id(b).endsWith("_door")) {
                            n = turned(turned(b, "facing", opposite(facing(side))), "half", j == 0 ? "lower" : "upper");
                        }
                        c.put(q, n);
                    }
                }
            }
        }
    }

    private BlockState block2(Part p, String otherwise) {
        return p.with.containsKey("block") ? block(p, otherwise) : state(materials.getOrDefault("window", otherwise));
    }

    private static String opposite(String d) {
        return Direction.byName(d).getOpposite().getSerializedName();
    }

    // ---- telling what it looks like

    static Map<String, Integer> count(Map<BlockPos, BlockState> c) {
        Map<String, Integer> out = new TreeMap<>();
        c.values().forEach(s -> {
            if (!s.isAir()) {
                out.merge(Things.id(s), 1, Integer::sum);
            }
        });
        return out;
    }

    /** Letters for the blocks, the first letter of the name where that is free. */
    static Map<String, Character> letters(Map<BlockPos, BlockState> c) {
        Map<String, Character> out = new LinkedHashMap<>();
        List<Map.Entry<String, Integer>> all = new ArrayList<>(count(c).entrySet());
        all.sort((a, b) -> b.getValue() - a.getValue());
        for (var e : all) {
            String n = Things.bare(e.getKey());
            String tries = n.replaceAll("[^a-z]", "") + n.replaceAll("[^a-z]", "").toUpperCase() + "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
            for (char l : tries.toCharArray()) {
                if (!out.containsValue(l)) {
                    out.put(e.getKey(), l);
                    break;
                }
            }
        }
        return out;
    }

    /** side: front, back, left, right, top, or a cut like y=3, x=4, z=2. */
    static String view(Cells c, String side) {
        Box b = bounds(c);
        Map<String, Character> l = letters(c);
        java.util.regex.Matcher cut = java.util.regex.Pattern.compile("([xyz])\\s*=?\\s*(-?\\d+)").matcher(side);
        char axis = 0;
        int at = 0;
        if (cut.find()) {
            axis = cut.group(1).charAt(0);
            at = Integer.parseInt(cut.group(2));
        }
        boolean top = axis == 'y' || side.matches("top|above|plan"), sideways = axis == 'x' || side.matches("left|right");
        boolean mirrored = side.matches("back|left");
        int wide = sideways ? b.d : b.w, high = top ? b.d : b.h, deep = top ? b.h : sideways ? b.w : b.d;
        if (wide > 70 || high > 70) {
            return "too big to draw";
        }
        StringBuilder out = new StringBuilder(axis != 0 ? "cut at " + axis + "=" + at : "from " + side).append(top ? " (front is below)" : "").append('\n');
        for (int row = 0; row < high; row++) {
            int v = top ? b.z + high - 1 - row : b.y + high - 1 - row;
            out.append(String.format("%3d ", v));
            for (int col = 0; col < wide; col++) {
                int u = (sideways ? b.z : b.x) + (mirrored ? wide - 1 - col : col);
                char seen = '.';
                for (int k = 0; k < deep && seen == '.'; k++) {
                    int x, y, z;
                    if (top) {
                        x = u;
                        z = v;
                        y = b.y + deep - 1 - k;
                    } else if (sideways) {
                        z = u;
                        y = v;
                        x = side.equals("left") ? b.x + k : b.x + deep - 1 - k;
                    } else {
                        x = u;
                        y = v;
                        z = side.equals("back") ? b.z + deep - 1 - k : b.z + k;
                    }
                    if (axis != 0 && (axis == 'x' ? x : axis == 'y' ? y : z) != at) {
                        continue;
                    }
                    BlockState s = c.get(new BlockPos(x, y, -z));
                    if (s != null && !s.isAir()) {
                        seen = l.getOrDefault(Things.id(s), '?');
                    }
                }
                out.append(seen);
            }
            out.append('\n');
        }
        out.append("    ");
        for (int col = 0; col < wide; col++) {
            int u = (sideways ? b.z : b.x) + (mirrored ? wide - 1 - col : col);
            out.append(Math.abs(u) % 10);
        }
        out.append(sideways ? " (z)" : " (x)");
        return out.toString();
    }

    static String legend(Cells c) {
        List<String> out = new ArrayList<>();
        letters(c).forEach((n, l) -> out.add(l + " " + n));
        return String.join(", ", out);
    }

    /** Size, material and what a builder would look for first. */
    static String summary(Cells c) {
        Box b = bounds(c);
        int solid = 0, mirror = 0;
        for (var e : c.entrySet()) {
            if (!e.getValue().isAir()) {
                solid++;
                BlockState o = c.get(new BlockPos(2 * b.x + b.w - 1 - e.getKey().getX(), e.getKey().getY(), e.getKey().getZ()));
                mirror += o != null && o.getBlock() == e.getValue().getBlock() ? 1 : 0;
            }
        }
        return b.w + " wide, " + b.h + " high, " + b.d + " deep; " + solid + " blocks: " + Things.list(count(c)) + "; "
                + (solid == 0 ? "empty" : mirror == solid ? "left and right are equal" : "left and right differ at " + (solid - mirror) + " blocks" + (mirror > 0.7 * solid ? " (it looks lopsided, unless that is meant; a door or stairs may be the reason)" : ""))
                + "; " + inside(c, b);
    }

    /** Is there a room inside, and can one walk in? */
    private static String inside(Cells c, Box b) {
        java.util.Set<BlockPos> out = new java.util.HashSet<>();
        java.util.ArrayDeque<BlockPos> todo = new java.util.ArrayDeque<>();
        BlockPos start = new BlockPos(b.x - 1, b.y, -(b.z - 1));
        out.add(start);
        todo.add(start);
        while (!todo.isEmpty()) {
            BlockPos p = todo.poll();
            for (Direction d : Direction.values()) {
                BlockPos q = p.relative(d);
                int z = -q.getZ();
                BlockState s = c.get(q);
                if (q.getX() >= b.x - 1 && q.getX() <= b.x + b.w && q.getY() >= b.y && q.getY() <= b.y + b.h && z >= b.z - 1 && z <= b.z + b.d
                        && (s == null || s.isAir()) && out.add(q)) {
                    todo.add(q);
                }
            }
        }
        int closed = 0;
        for (int x = b.x; x < b.x + b.w; x++) {
            for (int y = b.y; y < b.y + b.h; y++) {
                for (int z = b.z; z < b.z + b.d; z++) {
                    BlockPos q = new BlockPos(x, y, -z);
                    BlockState s = c.get(q);
                    closed += (s == null || s.isAir()) && !out.contains(q) ? 1 : 0;
                }
            }
        }
        return closed == 0 ? "no closed room" : closed + " free blocks inside that nothing opens to (doors count as closed)";
    }
}
