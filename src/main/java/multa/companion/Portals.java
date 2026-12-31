package multa.companion;

import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** The ways into the other dimensions: it remembers every portal it went through or saw, uses them, and builds one if there is none. */
final class Portals {
    static final String OVERWORLD = "minecraft:overworld", NETHER = "minecraft:the_nether", END = "minecraft:the_end";

    static final class Portal {
        String dimension = "", at = "", to = "";
    }

    private Portals() {}

    static List<Portal> load(String file) {
        List<Portal> p = Settings.read(file, new TypeToken<ArrayList<Portal>>() {}.getType());
        return p == null ? new ArrayList<>() : p;
    }

    static String here() {
        return Guard.dimension(Acts.level());
    }

    /** "nether" as the game calls it, or null. */
    static String named(String wish) {
        String w = Things.clean(wish).replaceFirst("^(minecraft|the)_", "").replaceFirst("^the_", "");
        return w.matches("nether|hell") ? NETHER : w.equals("end") ? END : w.matches("overworld|normal_world|surface") ? OVERWORLD : null;
    }

    static String plain(String dimension) {
        return dimension.replaceFirst("minecraft:(the_)?", "").replaceFirst("^(nether|end)$", "the $1").replaceFirst("^overworld$", "the overworld");
    }

    private static List<BlockPos> seen(String to, int radius) {
        String d = here(), kind = to.equals(END) || d.equals(END) ? "end_portal" : "nether_portal";
        return Works.find(s -> Things.id(s).equals(kind), radius, 40);
    }

    static void note(BlockPos at, String dimension, String to) {
        List<Portal> all = Multa.cur.portals;
        if (all.stream().noneMatch(p -> p.dimension.equals(dimension) && p.to.equals(to) && Things.pos(p.at).closerThan(at, 6))) {
            Portal p = new Portal();
            p.dimension = dimension;
            p.at = Things.at(at);
            p.to = to;
            all.add(p);
            if (all.size() > 40) {
                all.removeFirst();
            }
            Settings.write(Settings.dir.resolve(Multa.cur.portalFile()), Settings.GSON.toJson(all));
        }
    }

    /** Every tick: it went through one, by itself or behind a player. */
    static void watch(Multa m) {
        String d = Guard.dimension(m.body.level());
        BlockPos p = m.body.blockPosition();
        if (!m.lastWorld.isEmpty() && !m.lastWorld.equals(d)) {
            if (!m.lastWorld.equals(END)) {
                note(m.lastSpot, m.lastWorld, d);
            }
            if (!d.equals(END) && !m.lastWorld.equals(END)) {
                note(p, d, m.lastWorld);
            }
            Companion.log("is in " + plain(d) + " now, at " + Things.at(p));
        }
        m.lastWorld = d;
        m.lastSpot = p;
    }

    static String line() {
        return String.join("; ", Multa.cur.portals.stream().map(p -> "in " + plain(p.dimension) + " at " + p.at + " to " + plain(p.to)).toList());
    }

    static Job travel(String to) {
        if (here().equals(to)) {
            return Tools.now("ok: I am in " + plain(to) + " already");
        }
        if (here().equals(END) && !to.equals(OVERWORLD) || here().equals(NETHER) && to.equals(END)) { // only by way of the overworld
            return Tools.then(travel(OVERWORLD), () -> travel(to));
        }
        return new Go(to);
    }

    private static final class Go extends Job.Script {
        private final String to, from = here();
        private final Set<BlockPos> bad = new java.util.HashSet<>();
        private BlockPos gate;
        private int step, tries;
        private boolean built, out;

        Go(String to) {
            this.to = to;
        }

        @Override
        Job next() {
            if (!here().equals(from)) {
                if (!out && in(Works.here())) { // whoever stays inside cannot go back later
                    out = true;
                    return outside();
                }
                return here().equals(to) ? done("ok: I am in " + plain(to) + " now, at " + Things.at(Works.here()) + "; the way back is remembered") : fail("came out in " + plain(here()));
            }
            if (!out && in(Works.here())) {
                out = true;
                return outside();
            }
            if (step == 0) { // one it sees, else the nearest it remembers
                gate = seen(to, 48).stream().filter(p -> bad.stream().noneMatch(b -> b.closerThan(p, 5))).findFirst().orElse(null);
                if (gate != null) {
                    BlockPos g = gate;
                    gate = seen(to, 48).stream().filter(p -> p.closerThan(g, 5)).min(Comparator.comparingInt(BlockPos::getY)).orElse(g);
                    step = 1;
                    return new Acts.Walk(b -> b.distSqr(gate) <= 2.1, b -> Acts.Walk.flat(b, gate), false, "the portal");
                }
                Portal known = Multa.cur.portals.stream().filter(p -> p.dimension.equals(from) && p.to.equals(to) && !bad.contains(Things.pos(p.at)))
                        .min(Comparator.comparingDouble(p -> Things.pos(p.at).distSqr(Works.here()))).orElse(null);
                if (known != null) {
                    bad.add(Things.pos(known.at)); // once is enough: near it, it is seen
                    gate = Things.pos(known.at);
                    step = 2;
                    return Mine.byDay(() -> Trail.travel(Things.pos(known.at), 4, false), null);
                }
                if (to.equals(END) || from.equals(END)) {
                    return fail("I know no portal to " + plain(to) + (to.equals(END) ? "; it is in a stronghold, eyes of ender show the way" : ""));
                }
                Portal far = Multa.cur.portals.stream().filter(p -> p.dimension.equals(from) && p.to.equals(to)).findFirst().orElse(null);
                if (far != null && Acts.have("obsidian") < 14) { // it exists, only the way there was barred: better than looking for diamonds
                    bad.clear();
                    return tries++ > 2 ? fail("I cannot get to the portal at " + far.at + (Job.ok(last) ? "" : ": " + last.replace(Job.FAILED, ""))) : Job.pause(60);
                }
                if (built) {
                    return fail("the portal does not work" + (Job.ok(last) ? "" : ": " + last.replace(Job.FAILED, "")));
                }
                step = 3;
                return Acts.have("flint_and_steel") > 0 ? Job.pause(0) : new Works.Get("flint_and_steel", 1, Set.of());
            }
            if (step == 1) {
                if (!Job.ok(last)) {
                    bad.add(gate);
                    step = 0;
                    return tries++ > 4 ? fail("I cannot get to the portal at " + Things.at(gate) + ": " + last.replace(Job.FAILED, "")) : Job.pause(1);
                }
                step = 9;
                return into(gate);
            }
            if (step == 2) { // near the remembered one
                step = 0;
                if (Job.ok(last) && Works.here().closerThan(gate, 8) && Acts.level().isLoaded(gate) && seen(to, 24).isEmpty()) { // gone or gone out
                    BlockPos g = gate;
                    Multa.cur.portals.removeIf(p -> p.dimension.equals(from) && Things.pos(p.at).equals(g));
                }
                return Job.pause(1);
            }
            if (step == 3) {
                if (!Job.ok(last)) {
                    return fail("there is no portal here that I know, and for a new one I miss flint_and_steel: " + last.replace(Job.FAILED, ""));
                }
                step = 4;
                JsonObject d = new JsonObject();
                d.addProperty("name", "nether_portal");
                com.google.gson.JsonArray parts = new com.google.gson.JsonArray();
                parts.add("frame: drawing view=front rows=ooo/o-o/o-o/o-o/ooo key=o:obsidian".replace("ooo", "oooo").replace("o-o", "o--o"));
                d.add("parts", parts);
                String r = Plans.design(d).tick();
                if (!Job.ok(r)) {
                    return fail(r);
                }
                JsonObject a = new JsonObject();
                a.addProperty("name", "nether_portal");
                if (!Life.active() || !Life.home()) {
                    a.addProperty("from", Things.at(Works.here()));
                    a.addProperty("forward", 3);
                }
                a.addProperty("again", "true");
                return Plans.build(a);
            }
            if (step == 4) {
                Design d = Plans.find("nether_portal");
                if (!Job.ok(last) || d == null || d.at.isEmpty()) {
                    return fail("a portal needs 14 obsidian and could not be built: " + last.replace(Job.FAILED, ""));
                }
                gate = Works.find(s -> Things.id(s).equals("obsidian"), 24, 60).stream().filter(p -> Acts.level().getBlockState(p.above()).isAir() && p.closerThan(Things.pos(d.at), 6))
                        .min(Comparator.comparingInt(BlockPos::getY)).orElse(null);
                if (gate == null) {
                    return fail("the portal does not stand");
                }
                step = 5;
                return Acts.Walk.near(gate, 3, false);
            }
            if (step == 5) {
                built = true;
                step = 0;
                if (!Acts.hold(s -> Things.id(s).equals("flint_and_steel"))) {
                    return fail("no flint_and_steel in the bag");
                }
                String lit = Acts.useTop(gate);
                Companion.log("lights the portal: " + lit);
                return Job.pause(10);
            }
            step = 0; // stood in it, and nothing happened
            bad.add(gate);
            return tries++ > 4 ? fail("the portal at " + Things.at(gate) + " does not take me") : Job.pause(1);
        }

        private static boolean in(BlockPos p) {
            return Things.id(Acts.level().getBlockState(p)).endsWith("_portal");
        }

        private static Job outside() {
            return Tools.then(new Acts.Walk(q -> !in(q) && !in(q.above()), q -> 0, false, "beside the portal").anyhow(), () -> Job.pause(20));
        }

        /** Steps into it and waits until the world changes. */
        private Job into(BlockPos p) {
            return new Job() {
                private int time;

                @Override
                public String tick() {
                    out = false;
                    if (!here().equals(from)) {
                        Acts.still();
                        return time++ < 40 ? null : "ok"; // the land over there has to come first
                    }
                    if (time++ > 400) {
                        Acts.still();
                        return FAILED + "nothing happened in the portal";
                    }
                    Vec3 to = Vec3.atBottomCenterOf(p);
                    boolean in = Math.hypot(to.x - Acts.me().getX(), to.z - Acts.me().getZ()) < 0.25;
                    Acts.face(to.add(0, 1.5, 0));
                    Acts.me().zza = in ? 0 : 0.5F;
                    Acts.me().setJumping(!in && Acts.me().horizontalCollision);
                    return null;
                }

                @Override
                public void cancel() {
                    Acts.still();
                }

                @Override
                public String progress() {
                    return "going through the portal";
                }
            };
        }

        @Override
        public String progress() {
            return "on the way to " + plain(to) + (super.progress().isEmpty() ? "" : ": " + super.progress());
        }
    }
}
