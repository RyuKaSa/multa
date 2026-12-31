package multa.companion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Fighting without the model. Each multa has one. It looks around now and then, weighs what it sees against what it has, and then for as long
 * as the danger lasts it moves the body: each kind of monster has a style, and the steps are chosen by adding up what all of them together would do.
 */
final class Combat {
    enum Style {
        /** Walks up and bites: one blow at arm's length, then out of its reach. */
        BRAWL,
        /** The same, but no blow of it may land: more distance, the axe, the shield. */
        HEAVY,
        /** One blow while it is not lit, then away. */
        CREEPER,
        /** Shoots: sideways up to it, the shield up while it draws. */
        ARCHER,
        /** Throws and casts: straight at it, and it gets no rest. */
        CASTER,
        /** Comes from above: stand, look at it, hit when it dives; the bow meanwhile. */
        FLYER,
        /** Teleports: running is useless. */
        GAZE,
        /** Never. */
        TERROR
    }

    /** What is known about a kind: its style, the damage of a hit where the game does not say it, the seconds between hits, and how much of that lands on somebody who fights well. */
    record Kind(Style style, double damage, double period, double lands) {}

    private static final Map<EntityType<?>, Kind> KINDS = new IdentityHashMap<>();

    private static Kind kind(LivingEntity e) {
        return KINDS.computeIfAbsent(e.getType(), t -> switch (Things.id(e)) {
            case "creeper" -> new Kind(Style.CREEPER, 22, 6, 0.06);
            case "skeleton", "stray", "bogged", "parched" -> new Kind(Style.ARCHER, 4, 1.4, 0.25);
            case "pillager" -> new Kind(Style.ARCHER, 5, 2, 0.3);
            case "blaze" -> new Kind(Style.ARCHER, 5, 2, 0.5);
            case "guardian", "elder_guardian", "breeze", "shulker" -> new Kind(Style.ARCHER, 6, 3, 0.6);
            case "witch" -> new Kind(Style.CASTER, 6, 3, 0.5);
            case "evoker", "illusioner" -> new Kind(Style.CASTER, 10, 5, 0.5);
            case "phantom", "vex", "ghast" -> new Kind(Style.FLYER, 6, 4, 0.4);
            case "enderman" -> new Kind(Style.GAZE, 7, 1, 0.3);
            case "vindicator", "piglin_brute", "ravager", "hoglin", "zoglin", "wither_skeleton" -> new Kind(Style.HEAVY, 10, 1, 0.12);
            case "warden", "creaking", "wither", "ender_dragon", "giant" -> new Kind(Style.TERROR, 40, 2, 1);
            case "cave_spider" -> new Kind(Style.BRAWL, 5, 1, 0.12);
            case "spider" -> new Kind(Style.BRAWL, 3, 1, 0.05);
            default -> new Kind(Style.BRAWL, 3, 1, 0.02);
        });
    }

    private static final class Foe {
        final LivingEntity e;
        Kind kind;
        boolean sees, after, spared;
        double far, gap;
        int drew, seen = -9999;

        Foe(LivingEntity e) {
            this.e = e;
            kind = kind(e);
            if (kind.style == Style.BRAWL && Things.id(e.getMainHandItem()).matches("trident|bow|crossbow")) {
                kind = new Kind(Style.ARCHER, 8, 2, 0.3);
            }
            spared = Guard.spares(e) != null;
        }

        double damage() {
            double d = kind.damage;
            if (kind.style != Style.CREEPER && kind.style != Style.ARCHER && kind.style != Style.CASTER && kind.style != Style.TERROR
                    && e.getAttributes().hasAttribute(Attributes.ATTACK_DAMAGE)) {
                d = Math.max(1, e.getAttributeValue(Attributes.ATTACK_DAMAGE)) * switch (Acts.level().getDifficulty()) {
                    case EASY -> 0.7;
                    case HARD -> 1.5;
                    default -> 1;
                };
            }
            return d;
        }

        boolean bites() {
            return kind.style == Style.BRAWL || kind.style == Style.HEAVY || kind.style == Style.GAZE;
        }
    }

    /** How far it looks when nothing is near, and how often. */
    private static final int WIDE = 32, IDLE = 20, BUSY = 4;

    /** For tests: writes down what it does. */
    private static final boolean TRACE = java.nio.file.Files.exists(java.nio.file.Path.of("trace-combat"));

    private final Multa m;
    private final List<Foe> foes = new ArrayList<>();
    private final List<LivingEntity> calm = new ArrayList<>();
    private final Map<Integer, Integer> unreachable = new HashMap<>();
    private int looked = -99, decided = -99, since, struck, good, quietSince, side = 1, turned, cornered, walkFailed, met;
    private boolean on, flees;
    private double margin = 9;
    private LivingEntity mark;
    private Vec3 step = Vec3.ZERO;
    private Vec3 haven;
    private Acts.Walk walk;
    private BlockPos walkTo;
    private Job meal;
    /** Where it stood when it began. */
    BlockPos stood;

    Combat(Multa m) {
        this.m = m;
    }

    boolean on() {
        return on;
    }

    /** More than it can win against. */
    boolean losing() {
        return margin < 1;
    }

    /** Does somebody shoot at it? */
    boolean shot() {
        return foes.stream().anyMatch(f -> (f.kind.style == Style.ARCHER || f.kind.style == Style.CASTER) && f.sees && f.after && f.far < 20);
    }

    LivingEntity mark() {
        return on && !flees ? mark : null;
    }

    private int time() {
        return m.body.tickCount;
    }

    // ---- looking around

    private void look() {
        int every = on || foes.stream().anyMatch(f -> f.e.distanceToSqr(m.body) < 24 * 24) ? BUSY : IDLE;
        int t = time();
        if (t - looked < every && t >= looked) {
            if (on) {
                measure();
            }
            return;
        }
        looked = t;
        int r = every == IDLE || t % 20 < BUSY ? WIDE : 20;
        Map<LivingEntity, Foe> old = new IdentityHashMap<>();
        foes.forEach(f -> old.put(f.e, f));
        foes.clear();
        calm.clear();
        for (Mob e : Acts.level().getEntitiesOfClass(Mob.class, m.body.getBoundingBox().inflate(r, r == WIDE ? 24 : 16, r), x -> x.isAlive() && (x instanceof Enemy || x.getTarget() == m.body))) {
            LivingEntity prey = e.getTarget();
            boolean neutral = e instanceof net.minecraft.world.entity.NeutralMob || Things.id(e).equals("piglin");
            if (neutral && prey == null) {
                if (Things.id(e).equals("enderman")) {
                    calm.add(e);
                }
                continue;
            }
            Foe f = old.getOrDefault(e, new Foe(e));
            f.sees = Acts.sees(e);
            f.seen = f.sees ? t : f.seen;
            f.after = prey == m.body || prey != null && friend(prey) && prey.distanceToSqr(m.body) < 24 * 24
                    || m.body.getLastHurtByMob() == e && t - m.body.getLastHurtByMobTimestamp() < 100;
            foes.add(f);
        }
        for (Foe f : old.values()) { // measure() sees to what the dead ones have dropped
            if (!f.e.isAlive()) {
                foes.add(f);
            }
        }
        for (Foe f : old.values()) { // seen a moment ago but outside of the small circle
            if (r != WIDE && f.e.isAlive() && !foes.contains(f) && foes.stream().noneMatch(g -> g.e == f.e) && f.e.distanceToSqr(m.body) < WIDE * WIDE) {
                foes.add(f);
            }
        }
        measure();
    }

    private void measure() {
        for (var i = foes.iterator(); i.hasNext(); ) {
            Foe f = i.next();
            if (!f.e.isAlive() || f.e.level() != m.body.level()) {
                if (f.far < 22 && (on || f.after) && f.e.level() == m.body.level()) {
                    m.loot.watch(f.e.getBoundingBox().inflate(1.5));
                }
                i.remove();
                continue;
            }
            f.far = f.e.distanceTo(m.body);
            if (f.e.isUsingItem() && f.e.getTicksUsingItem() >= 13) {
                f.drew = time();
            }
            f.gap = Math.max(0, Math.hypot(f.e.getX() - m.body.getX(), f.e.getZ() - m.body.getZ()) - f.e.getBbWidth() / 2);
        }
    }

    private static boolean friend(Entity e) {
        return e instanceof net.minecraft.world.entity.player.Player || e instanceof net.minecraft.world.entity.npc.villager.AbstractVillager;
    }

    /** The others that fight beside it, whoever they belong to. */
    private List<Multa> mates(double near) {
        List<Multa> out = new ArrayList<>(4);
        for (Multa o : Multa.ALL) {
            if (o != m && o.body != null && o.body.isAlive() && o.body.level() == m.body.level() && o.body.distanceToSqr(m.body) < near * near) {
                out.add(o);
            }
        }
        return out;
    }

    // ---- can it win

    private static double bite(ItemStack s) { // damage of one blow
        String n = Things.id(s);
        int of = n.startsWith("netherite") ? 4 : n.startsWith("diamond") ? 3 : n.startsWith("iron") ? 2 : n.startsWith("stone") || n.startsWith("copper") ? 1 : 0;
        return n.endsWith("_sword") ? 4 + of : n.endsWith("_axe") ? new int[] {7, 9, 9, 9, 10}[of] : n.equals("trident") ? 9 : n.equals("mace") ? 6 : n.endsWith("_pickaxe") ? 2 + of : n.endsWith("_shovel") ? 2.5 + of : 1;
    }

    private static double rate(ItemStack s) { // blows a second, not more than the game lets hurt
        String n = Things.id(s);
        return n.endsWith("_sword") ? 1.6 : n.endsWith("_axe") ? 0.9 : n.equals("trident") ? 1.1 : n.equals("mace") ? 0.6 : n.endsWith("_pickaxe") ? 1.2 : n.endsWith("_shovel") ? 1 : 2;
    }

    /** The slot of the best weapon for this one, or -1 for bare hands: the axe where one blow has to count, the sword for the rest. */
    private int weapon(Foe f) {
        boolean once = f != null && (f.kind.style == Style.CREEPER || f.kind.style == Style.HEAVY || f.kind.style == Style.FLYER);
        int best = -1;
        double most = 2.2;
        for (int i = 0; i < 36; i++) {
            ItemStack s = m.body.getInventory().getItem(i);
            if (s.isEmpty() || s.isDamageableItem() && s.getMaxDamage() - s.getDamageValue() < 3) {
                continue;
            }
            double b = bite(s);
            double v = b <= 1 ? 0 : once ? b * (0.6 + 0.4 * rate(s)) : b * rate(s);
            if (Things.id(s).matches(".*_(pickaxe|shovel)")) {
                v *= 0.6;
            }
            if (v > most) {
                most = v;
                best = i;
            }
        }
        return best;
    }

    /** The shield belongs into the other hand. */
    static void arms() {
        if (Acts.me().getOffhandItem().isEmpty()) {
            int s = Acts.slot(i -> Things.id(i).equals("shield"));
            if (s >= 0) {
                Acts.me().setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, Acts.me().getInventory().removeItemNoUpdate(s));
            }
        }
    }

    private boolean shield() {
        return Things.id(m.body.getOffhandItem()).equals("shield");
    }

    private int bow() {
        int s = Acts.slot(i -> Things.id(i).equals("bow") && i.getMaxDamage() - i.getDamageValue() > 2);
        return s >= 0 && Acts.have(i -> Things.id(i).matches("arrow|spectral_arrow|tipped_arrow")) > 0 ? s : -1;
    }

    /** Above 1 it should win: what it can take, divided by what it would have to take until all of them are gone. */
    private double weigh() {
        int w = weapon(null);
        ItemStack arm = w < 0 ? ItemStack.EMPTY : m.body.getInventory().getItem(w);
        double dps = bite(arm) * rate(arm);
        List<Foe> all = new ArrayList<>();
        for (Foe f : foes) {
            if (f.kind.style == Style.TERROR && (f.after || f.far < 28)) {
                return 0;
            }
            if (f.spared || f.kind.style == Style.TERROR || f.far > 28 || !(f.after || time() - f.seen < 200 && f.far < (flees ? 24 : 16))) {
                continue;
            }
            all.add(f);
        }
        if (all.isEmpty()) {
            return 9;
        }
        List<Multa> mates = mates(16);
        double help = 1;
        for (Multa o : mates) {
            help += o.combat.flees || o.body.getHealth() < 7 ? 0 : 0.8;
        }
        all.sort(Comparator.comparingDouble(f -> f.e.getHealth() / (f.damage() * f.kind.lands / f.kind.period)));
        double armour = m.body.getArmorValue(), hurt = 0, clock = 0;
        boolean shield = shield(), bow = bow() >= 0;
        double sweep = Things.id(arm).endsWith("_sword") && all.stream().filter(Foe::bites).count() >= 3 ? 1.3 : 1;
        for (int i = 0; i < all.size(); i++) {
            Foe f = all.get(i);
            double kill = f.e.getHealth() * (1 + 0.04 * f.e.getArmorValue()) / dps / sweep
                    + (f.kind.style == Style.ARCHER || f.kind.style == Style.CASTER ? 2.5 : f.kind.style == Style.CREEPER ? 3 : f.kind.style == Style.FLYER ? bow ? 3 : 8 : 1);
            clock = kill / help;
            int bites = 0;
            for (int j = i; j < all.size(); j++) {
                Foe g = all.get(j);
                if (g.bites() && ++bites > 5) {
                    continue; // more of them do not reach it at the same time
                }
                double d = g.damage(), cut = Math.min(20, Math.max(armour / 5, armour - d / 2)) / 25;
                hurt += clock / help * d * (1 - cut) * g.kind.lands * (shield && g.kind.style != Style.BRAWL ? 0.5 : 1) * (bow && g.kind.style == Style.CREEPER ? 0.5 : 1) / g.kind.period;
            }
        }
        double have = m.body.getHealth() + m.body.getAbsorptionAmount() + (m.body.getFoodData().getFoodLevel() >= 18 ? clock * 0.3 : 0) - 3;
        if (all.size() > 1 && Multa.caged(m.body.blockPosition())) { // there will be no end of them
            hurt *= 4;
        }
        return Math.max(0, have) / Math.max(0.1, hurt);
    }

    // ---- what to do

    /** Whether this one is reason enough to leave the work. */
    private boolean pressing(Foe f) {
        if (lures(f)) {
            return false;
        }
        double r = switch (f.kind.style) {
            case CREEPER -> f.sees ? 16 : f.after ? 8 : 0;
            case ARCHER, CASTER -> f.after ? 18 : 0;
            case FLYER -> f.after ? 24 : 0;
            case TERROR -> f.after ? 32 : 24;
            case GAZE -> f.after ? 32 : 0;
            default -> f.after ? 9 : 0;
        };
        return f.far < r && (f.sees || f.far < 6 || f.kind.style == Style.TERROR);
    }

    /** Whoever goes down after one of them, and then after the next, ends in the cave where they all come from. */
    private boolean lures(Foe f) {
        return on && !flees && f.far > 7 && f.kind.style != Style.TERROR && f.e.getY() < ground - 5;
    }

    /** Not yet a danger, but it goes for it when that is easy. */
    private boolean wanted(Foe f) {
        if (lures(f)) {
            return false;
        }
        if (f.e.getY() < m.body.getY() - 5 || Works.bare() && !f.after && f.far > 12 && f.kind.style != Style.CREEPER) { // down in a ravine or a cave more of them wait
            return false;
        }
        return f.sees && !f.spared && (f.kind.style == Style.CREEPER && f.far < 24 || f.kind.style == Style.ARCHER && Things.id(f.e).matches("skeleton|stray|bogged|parched") && f.far < 16
                || f.after && f.far < 20 && ((Mob) f.e).getTarget() != m.body);
    }

    private boolean reachable(Foe f) {
        return unreachable.getOrDefault(f.e.getId(), 0) < time();
    }

    private void decide() {
        decided = time();
        margin = weigh();
        boolean presses = false, wants = false;
        for (Foe f : foes) {
            presses |= pressing(f) && (reachable(f) || f.far < 4);
            wants |= wanted(f) && reachable(f);
        }
        boolean weak = m.body.getHealth() <= Settings.now.weak;
        boolean was = on;
        if (presses || on && foes.stream().anyMatch(f -> f.after && f.far < (f.kind.style == Style.TERROR ? 40 : flees ? 22 : 14) && (flees || reachable(f)))) {
            quietSince = time();
        }
        boolean goes = presses || wants && margin > (Works.bare() ? 2.5 : 1.6) && m.body.getHealth() >= (Works.bare() ? 15 : 11) && !Upkeep.shy() && m.body.containerMenu == m.body.inventoryMenu;
        if (!goes && on && flees && m.body.getHealth() < 14 && Works.food() >= 0 && time() - quietSince < 300) {
            goes = true; // eats first
        }
        on = goes || on && time() - quietSince < (flees ? 60 : 30) && !foes.isEmpty();
        if (!on) {
            if (was) {
                ends();
            }
            return;
        }
        if (!was) {
            begins();
        }
        // a decision holds for a while, or it would run to and fro
        boolean shooter = foes.stream().filter(f -> f.after && f.far < 20).allMatch(f -> f.kind.style == Style.ARCHER && f.far < 14); // whoever runs from an arrow has it in the back
        boolean bad = margin < (flees ? 1.3 : weak ? 1 : 0.6) * (shooter ? m.body.getHealth() <= 8 && Works.bare() ? 0.8 : 0.4 : 1) || flees && !shooter && m.body.getHealth() < 12 && Works.food() >= 0;
        good = bad ? time() : good;
        if (bad != flees && time() - since > (flees ? 40 : 10) && (bad || time() - good > 25)) {
            flees = bad;
            since = time();
            drop();
            Companion.log("combat: " + (flees ? "gets away from " : "turns to fight ") + names() + " (" + Math.round(margin * 100) + "%, health " + Math.round(m.body.getHealth()) + ")");
        }
        choose();
    }

    private String names() {
        Map<String, Integer> n = new java.util.TreeMap<>();
        foes.stream().filter(f -> f.after || pressing(f) || wanted(f)).forEach(f -> n.merge(Things.id(f.e), 1, Integer::sum));
        List<String> out = new ArrayList<>();
        n.forEach((k, v) -> out.add(v + " " + k));
        return String.join(", ", out);
    }

    private double ground;

    private void begins() {
        ground = m.body.getY();
        met = since = quietSince = time();
        flees = margin < 0.6;
        cornered = 0;
        m.leaves();
        stood = m.body.blockPosition().immutable();
        arms();
        Companion.log("combat: " + (flees ? "gets away from " : "fights ") + names() + " (" + Math.round(margin * 100) + "%, health " + Math.round(m.body.getHealth()) + ")");
    }

    private void ends() {
        drop();
        lower();
        Acts.still();
        mark = null;
        Companion.log("combat: over after " + (time() - met) / 20 + " s, health " + Math.round(m.body.getHealth()));
        m.fought(stood);
    }

    private void drop() {
        if (walk != null) {
            walk.cancel();
            walk = null;
        }
        if (meal != null) {
            meal.cancel();
            meal = null;
        }
    }

    /** Stops for good, for example when it dies or is called away. */
    void cancel() {
        drop();
        on = flees = false;
        mark = null;
        foes.clear();
    }

    /** Whom to go for: what is worst and quickest gone; the others of the village take different ones, but all go for a big one. */
    private void choose() {
        List<Multa> mates = mates(24);
        Foe best = null;
        double most = -1e9;
        for (Foe f : foes) {
            if (f.spared || f.kind.style == Style.TERROR || !(f.after || pressing(f) || wanted(f)) || lures(f) || !reachable(f) && f.far > 4) {
                continue;
            }
            double v = switch (f.kind.style) {
                case CREEPER -> f.far < 8 ? 9 : 5;
                case ARCHER -> f.after ? 9 : 5;
                case CASTER -> 8;
                case FLYER -> f.far < 6 ? 6 : 1;
                case HEAVY -> 5;
                default -> 4;
            };
            v += (20 - Math.min(40, f.e.getHealth())) * 0.08 - f.far * (f.kind.style == Style.ARCHER ? 0.3 : 0.45) - (f.sees ? 0 : 4) + (f.e == mark ? 1.5 : 0);
            for (Multa o : mates) {
                if (o.combat.mark() == f.e) {
                    v += f.kind.style == Style.CREEPER ? -8 : f.e.getMaxHealth() > 30 ? 1 : -1.5;
                }
                if (((Mob) f.e).getTarget() == o.body && o.body.getHealth() < 9) {
                    v += 3; // helps the one that is hurt
                }
            }
            if (v > most) {
                most = v;
                best = f;
            }
        }
        LivingEntity now = best == null ? null : best.e;
        if (now != mark) {
            if (walk != null) {
                walk.cancel();
                walk = null;
            }
            mark = now;
        }
    }

    private Foe of(LivingEntity e) {
        for (Foe f : foes) {
            if (f.e == e) {
                return f;
            }
        }
        return null;
    }

    private static long spent;
    private static int turns;

    /** One tick. True while it needs the body. */
    boolean tick() {
        if (!TRACE) {
            return turn();
        }
        long t = System.nanoTime();
        boolean b = turn();
        spent += System.nanoTime() - t;
        if (++turns == 6000) {
            Companion.log("trace time: " + spent / 6000 / 1000.0 + " microseconds a turn");
            spent = turns = 0;
        }
        return b;
    }

    private boolean turn() {
        look();
        if (foes.isEmpty() && !on) {
            return false;
        }
        if (m.body.isPassenger() || m.body.isSleeping()) {
            return false;
        }
        if (time() - decided >= (on ? 5 : 3) || time() < decided) {
            decide();
        }
        if (!on) {
            return false;
        }
        m.fights = time();
        if (time() - turned > 70) {
            turned = time();
            side = -side;
        }
        if (flees) {
            flee();
        } else {
            fight();
        }
        if (TRACE && time() % 4 == 0 && mark != null) {
            Foe f = of(mark);
            Companion.log("trace " + time() + " " + Things.id(mark) + (f == null ? "" : String.format(" gap %.1f sees %s clear %s draw %d", f.gap, f.sees, Acts.Fight.clear(mark), mark.isUsingItem() ? mark.getTicksUsingItem() : -1)) + String.format(" arm %.2f hp %.0f step %.1f,%.1f z %.1f sprint %s walk %s foe hp %.0f", arm(), m.body.getHealth(), step.x, step.z, m.body.zza, m.body.isSprinting(), walk != null, mark.getHealth()));
        }
        if (m.body.isUsingItem()) { // the game slows a player down in their own client; here nobody else does it
            m.body.setSprinting(false);
            m.body.zza *= 0.2F;
            m.body.xxa *= 0.2F;
        }
        if (m.body.isInWater()) {
            m.body.setJumping(true);
        }
        return true;
    }

    // ---- the hands

    private boolean raised() {
        return m.body.isUsingItem() && m.body.getUsedItemHand() == InteractionHand.OFF_HAND;
    }

    private boolean draws() {
        return m.body.isUsingItem() && m.body.getUsedItemHand() == InteractionHand.MAIN_HAND && Things.id(m.body.getUseItem()).equals("bow");
    }

    private void lower() {
        if (raised() || draws()) {
            m.body.stopUsingItem();
        }
    }

    private void raise(Entity from) {
        if (draws()) {
            m.body.stopUsingItem();
        }
        if (!m.body.isUsingItem() && !m.body.getCooldowns().isOnCooldown(m.body.getOffhandItem())) {
            m.body.gameMode.useItem(m.body, Acts.level(), m.body.getOffhandItem(), InteractionHand.OFF_HAND);
        }
        Acts.face(from.getEyePosition());
    }

    private float arm() {
        return m.body.getAttackStrengthScale(0.5F);
    }

    /** The blow of this tick, if there is one. */
    private boolean strikes(Foe chosen) {
        Foe f = null;
        double most = -1;
        for (Foe g : foes) {
            if (g.spared || g.kind.style == Style.TERROR || g.far > 6 || !Acts.Fight.clear(g.e)) {
                continue;
            }
            double v = (g == chosen ? 2 : 0) + (g.bites() ? 3 - g.gap : g.kind.style == Style.CREEPER ? 4 : 1.5);
            if (v > most) {
                most = v;
                f = g;
            }
        }
        if (f == null) {
            return false;
        }
        int w = weapon(f);
        ItemStack now = m.body.getMainHandItem();
        if (w >= 0 && m.body.getInventory().getItem(w) != now && (bite(now) < 4 || arm() >= 0.95F && f == chosen)) {
            Acts.hold(w); // a new weapon has to be raised first
            m.body.resetAttackStrengthTicker();
            return false;
        }
        if (arm() < 0.95F) {
            return false;
        }
        lower();
        Vec3 aim = Acts.Fight.aim(f.e, m.body.getEyePosition());
        if (aim == null) {
            return false;
        }
        Acts.face(aim);
        // a sword sweeps around the one it hits, but not out of a run: the run throws one back, the sweep hurts many
        int beside = 0;
        boolean friends = false;
        for (Entity e : Acts.level().getEntities(m.body, f.e.getBoundingBox().inflate(1, 0.25, 1), x -> x != m.body && x instanceof LivingEntity)) {
            if (e == f.e) {
                continue;
            }
            friends |= Guard.spares(e) != null;
            beside++;
        }
        boolean pins = (f.kind.style == Style.ARCHER || f.kind.style == Style.CASTER) && nearest() > 3; // that one shall not get away
        m.body.setSprinting(friends || !pins && beside < 2 || !pins && !Things.id(m.body.getMainHandItem()).endsWith("_sword"));
        m.body.attack(f.e);
        struck = time();
        m.body.setSprinting(false);
        Acts.swing();
        m.body.resetAttackStrengthTicker();
        return true;
    }

    // ---- the bow

    /** Draws, aims and shoots. True while it is busy with that. */
    private boolean shoots(Foe f) {
        double nearest = nearest();
        boolean air = f.kind.style == Style.FLYER || f.kind.style == Style.ARCHER && f.e.getY() - m.body.getY() > 2.5;
        if (f.kind.style == Style.GAZE || Things.id(f.e).equals("breeze")) { // arrows never hit those
            return false;
        }
        long archers = foes.stream().filter(g -> g.kind.style == Style.ARCHER && g.sees && g.after && g.far < 20).count();
        boolean stale = time() - Math.max(met, struck) > 80 && nearest > 6; // it does not get at it
        if (f.kind.style == Style.ARCHER && !air && !stale && f.far < 14 && reachable(f) || !air && !stale && archers > (f.kind.style == Style.ARCHER ? 1 : 0)) { // somebody who shoots back: rather quickly up to it
            if (draws()) {
                m.body.stopUsingItem();
            }
            return false;
        }
        boolean fits = f.sees && !f.spared && f.far < 28 && f.far > (draws() ? 3 : air ? 5 : f.kind.style == Style.CREEPER || stale ? 5 : 8) && nearest > (draws() ? 2.6 : 5);
        int s = fits ? bow() : -1;
        if (s < 0 || !line(f.e)) {
            if (draws()) {
                m.body.stopUsingItem();
            }
            return false;
        }
        Vec3 aim = lead(f.e, m.body.getTicksUsingItem() >= 20 || !draws() ? 1 : Math.max(0.4, m.body.getTicksUsingItem() / 20.0));
        if (!draws()) {
            lower();
            Acts.hold(s);
            Acts.face(aim);
            m.body.gameMode.useItem(m.body, Acts.level(), m.body.getMainHandItem(), InteractionHand.MAIN_HAND);
            return draws();
        }
        Acts.face(aim);
        if (m.body.getTicksUsingItem() >= (f.far < 7 && !air ? 12 : 21)) {
            m.body.releaseUsingItem();
        }
        return true;
    }

    /** Where to look so that the arrow comes down on it: it flies 3 blocks a tick at first, slows down and falls. */
    private Vec3 lead(LivingEntity e, double power) {
        Vec3 eye = m.body.getEyePosition(), at = e.position().add(0, e.getBbHeight() * 0.6, 0), speed = new Vec3(e.getX() - e.xo, e.onGround() ? 0 : e.getY() - e.yo, e.getZ() - e.zo);
        double v = 3 * power, t = at.distanceTo(eye) / v;
        Vec3 to = at;
        for (int i = 0; i < 3; i++) {
            to = at.add(speed.scale(Math.min(t, 15)));
            double q = Math.min(0.9, 0.01 * to.distanceTo(eye) / v);
            t = -Math.log(1 - q) / 0.01005;
        }
        return to.add(0, 0.025 * t * (t + 1), 0);
    }

    /** Is nobody in the way whom it must not hit? */
    private boolean line(LivingEntity e) {
        Vec3 a = m.body.getEyePosition(), b = e.getEyePosition(), way = b.subtract(a);
        double len = way.length();
        Vec3 dir = way.normalize();
        for (Entity x : Acts.level().getEntities(m.body, new AABB(a, b.add(dir.scale(4))).inflate(1.2), o -> o instanceof LivingEntity && o != e && Guard.spares(o) != null)) {
            Vec3 to = x.getBoundingBox().getCenter().subtract(a);
            double along = to.dot(dir);
            if (along > 0 && along < len + 4 && to.subtract(dir.scale(along)).length() < 1.3 + along * 0.03) {
                return false;
            }
        }
        return true;
    }

    /** The nearest one that bites. */
    private double nearest() {
        double d = 99;
        for (Foe f : foes) {
            if (f.bites() && Math.abs(f.e.getY() - m.body.getY()) < 3) {
                d = Math.min(d, f.gap);
            }
        }
        return d;
    }

    // ---- the styles

    private void fight() {
        Foe f = of(mark);
        if (f == null) {
            choose();
            f = of(mark);
            if (f == null) { // nobody it can get at: waits with an eye on them
                Acts.still();
                steer(null, false);
                return;
            }
        }
        if (meal != null) {
            meal.cancel();
            meal = null;
        }
        // the shield: against an arrow on the string, a creeper that cannot be left in time, and heavy blows while the arm is not ready
        Foe from = null;
        boolean slow = m.body.hasEffect(net.minecraft.world.effect.MobEffects.SLOWNESS);
        if (shield()) {
            for (Foe g : foes) {
                if (g.kind.style == Style.CREEPER && g.far < 6 && ((Creeper) g.e).getSwelling(1) > (g.far < 4 ? 0.35 : 0.6)) {
                    from = g;
                    break;
                }
                if (g.kind.style == Style.ARCHER && g.sees && g.far < (slow || foes.size() == 1 ? 14 : 7) && ((Mob) g.e).getTarget() == m.body && g.e.isUsingItem() && g.e.getTicksUsingItem() > 11 && !(arm() >= 0.9F && Acts.Fight.clear(g.e)) && nearest() > 2.2) {
                    from = g;
                }
                if (g.kind.style == Style.HEAVY && g.gap < 2.6 && arm() < 0.8F && from == null) {
                    from = g;
                }
            }
        }
        if (from != null) {
            raise(from.e);
            steer(f, true);
            return;
        }
        if (raised()) {
            m.body.stopUsingItem();
        }
        if (shoots(f)) {
            if (walk != null) {
                walk.cancel();
                walk = null;
            }
            steer(null, true);
            return;
        }
        boolean hit = strikes(f);
        if (!hit && f.kind.style == Style.FLYER && f.far > 5) {
            Acts.face(f.e.getEyePosition());
        }
        // far away or round a corner: the way there has to be found
        if (f.kind.style == Style.GAZE && f.gap > 5) { // it comes by itself
            if (walk != null) {
                walk.cancel();
                walk = null;
            }
            Acts.face(f.e.position());
            steer(null, false);
            return;
        }
        boolean direct = f.sees && Math.abs(f.e.getY() - m.body.getY()) < 1.6;
        if (f.kind.style != Style.FLYER && f.gap > (direct ? f.kind.style == Style.ARCHER ? 16 : 9 : 2.5) && nearest() > 3.5 && !lit()) {
            goes(f);
            return;
        }
        if (walk != null) {
            walk.cancel();
            walk = null;
        }
        steer(f, true);
    }

    private boolean lit() {
        for (Foe f : foes) {
            if (f.kind.style == Style.CREEPER && f.far < 7 && ((Creeper) f.e).getSwellDir() > 0) {
                return true;
            }
        }
        return false;
    }

    private void goes(Foe f) {
        if (walk == null || walkTo.distSqr(f.e.blockPosition()) > 9 && time() % 10 == 0) {
            if (walk != null) {
                walk.cancel();
            }
            walkTo = f.e.blockPosition();
            walk = Acts.Walk.near(walkTo, 2, false);
            walk.patience = 1;
        }
        String r = walk.tick();
        if (r != null) {
            walk = null;
            if (!Job.ok(r)) {
                unreachable.put(f.e.getId(), time() + 200);
                mark = null;
            }
        }
    }

    private void flee() {
        Foe near = null;
        double shooters = 0;
        for (Foe f : foes) {
            if (near == null || f.far < near.far) {
                near = f;
            }
            if ((f.kind.style == Style.ARCHER || f.kind.style == Style.CASTER) && f.sees && f.far < 18) {
                shooters++;
            }
        }
        boolean room = near == null || near.far > (meal != null ? 5 : 9) && shooters == 0 && near.kind.style != Style.TERROR;
        if (room && m.body.getFoodData().getFoodLevel() < 20 && Works.food() >= 0) { // a bite whenever there is time for one
            Acts.still();
            if (meal == null) {
                lower();
                meal = Works.eat();
            }
            if (meal.tick() != null) {
                meal = null;
            }
            return;
        }
        if (meal != null) {
            meal.cancel();
            meal = null;
        }
        if (near == null) {
            Acts.still();
            return;
        }
        if (near.kind.style == Style.TERROR && near.far < 30) { // a way has to be found, and quietly as long as it does not know
            if (walk == null) {
                Vec3 at = near.e.position();
                walk = new Acts.Walk(p -> Math.hypot(p.getX() - at.x, p.getZ() - at.z) > 34, p -> Math.max(0, 34 - Math.hypot(p.getX() - at.x, p.getZ() - at.z)), false, "away from the " + Things.id(near.e));
                walk.patience = 1;
            }
            String r = time() < walkFailed ? "" : walk.tick();
            if (r == null) {
                return;
            }
            walk = null;
            if (!r.isEmpty() && !Job.ok(r)) {
                walkFailed = time() + 100;
            }
        }
        // somebody in reach is thrown back; that takes no time
        if (near.far < 4.5 && !near.spared && near.kind.style != Style.TERROR && arm() >= 0.95F) {
            strikes(near);
        }
        if (shield() && near.kind.style == Style.CREEPER && near.far < 5 && ((Creeper) near.e).getSwelling(1) > 0.5) {
            raise(near.e);
            return;
        }
        if (raised()) {
            m.body.stopUsingItem();
        }
        steer(null, false);
    }

    // ---- the steps

    /** Chooses the best of sixteen directions, or to stand, by adding up what each of them means for everybody around. */
    private void steer(Foe to, boolean faces) {
        if (time() % 2 == 0 || step == Vec3.ZERO) {
            Vec3 me = m.body.position(), best = Vec3.ZERO;
            double most = worth(me, Vec3.ZERO, to) - (flees ? 6 : 0);
            boolean any = false;
            haven = !flees ? null : mates(48).stream().filter(o -> o.body.getHealth() > 10 && !o.combat.flees).map(o -> o.body.position()).min(Comparator.comparingDouble(q -> q.distanceToSqr(me))).orElse(null);
            for (int i = 0; i < 16; i++) {
                double a = i * Math.PI / 8;
                Vec3 way = new Vec3(Math.cos(a), 0, Math.sin(a));
                if (!m.safe(way) || !open(way)) {
                    continue;
                }
                any = true;
                double v = worth(me.add(way.scale(flees ? 3 : 1.3)), way, to) + (way.dot(step) > 0.7 ? 0.4 : 0);
                if (flees && !Acts.level().noCollision(m.body, m.body.getBoundingBox().move(way.scale(3)).move(0, 1, 0))) {
                    v -= 5;
                }
                if (flees) {
                    v += cover(i, way);
                }
                if (v > most) { // a hole is a trap
                    v -= pit(way);
                }
                if (v > most - 3 && edge(way)) { // a blow or an arrow could push it down there
                    v -= 3;
                }
                if (v > most) {
                    most = v;
                    best = way;
                }
            }
            step = best;
            cornered = flees && (!any || best == Vec3.ZERO) ? cornered + 2 : 0;
            if (cornered > 10) { // no way out: then it fights for its life
                flees = false;
                since = time() + 60;
                cornered = 0;
                choose();
            }
        }
        if (step == Vec3.ZERO) {
            Acts.still();
        } else {
            boolean runs = !m.body.isUsingItem() && m.body.getFoodData().getFoodLevel() > 6 && (flees || to != null && to.gap > (to.kind.style == Style.ARCHER || to.kind.style == Style.CASTER ? 1.9 : 4.5) && step.dot(to.e.position().subtract(m.body.position())) > 0 || lit());
            if (runs) {
                Acts.face(m.body.getEyePosition().add(step.scale(4)));
            } else if (faces && to != null && !m.body.isUsingItem()) {
                Acts.face(to.kind.style == Style.GAZE ? to.e.position() : to.e.getEyePosition()); // it teleports away from a stare
            }
            float yaw = m.body.getYRot() * Mth.DEG_TO_RAD;
            Vec3 ahead = new Vec3(-Mth.sin(yaw), 0, Mth.cos(yaw)), left = new Vec3(ahead.z, 0, -ahead.x);
            m.body.zza = (float) step.dot(ahead);
            m.body.xxa = (float) step.dot(left);
            m.body.setSprinting(runs);
            m.body.setJumping(m.body.horizontalCollision && m.body.onGround());
        }
    }

    private final double[] hidden = new double[16];
    private final int[] hiddenAt = new int[16];

    /** Behind a tree or a hill no arrow gets it. Remembered for half a second. */
    private double cover(int i, Vec3 way) {
        if (Math.abs(time() - hiddenAt[i]) < 10) {
            return hidden[i];
        }
        hiddenAt[i] = time() - i % 4;
        double v = 0;
        int n = 0;
        Vec3 eye = m.body.getEyePosition().add(way.scale(4.5));
        for (Foe f : foes) {
            if ((f.kind.style == Style.ARCHER || f.kind.style == Style.CASTER) && f.far < 26 && n++ < 3) {
                v += Acts.level().clip(new net.minecraft.world.level.ClipContext(f.e.getEyePosition(), eye, net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, m.body)).getType()
                        == net.minecraft.world.phys.HitResult.Type.MISS ? 0 : 7;
            }
        }
        return hidden[i] = v;
    }

    private double pit(Vec3 way) {
        BlockPos p = BlockPos.containing(m.body.position().add(way.scale(1.3)).add(0, 0.1, 0));
        int deep = 0;
        while (deep < 3 && Acts.level().getBlockState(p.below(deep + 1)).getCollisionShape(Acts.level(), p.below(deep + 1)).isEmpty()) {
            deep++;
        }
        return deep == 0 ? 0 : deep == 1 ? 0.7 : 6;
    }

    private boolean edge(Vec3 way) {
        BlockPos p = BlockPos.containing(m.body.position().add(way.scale(4)));
        for (int i = 1; i >= -4; i--) {
            if (!Acts.level().getBlockState(p.above(i)).getCollisionShape(Acts.level(), p.above(i)).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private boolean open(Vec3 way) {
        AABB box = m.body.getBoundingBox().move(way.scale(0.7));
        return Acts.level().noCollision(m.body, box) || Acts.level().noCollision(m.body, box.move(0, 1, 0)) && !Acts.level().getBlockState(BlockPos.containing(m.body.position().add(way.scale(0.8)))).is(net.minecraft.tags.BlockTags.FENCES);
    }

    /** How good it is to be at this place in half a second. */
    private double worth(Vec3 at, Vec3 way, Foe to) {
        boolean ready = arm() > 0.75F && !m.body.isUsingItem();
        double v = 0;
        for (Foe f : foes) {
            if (f.far > 22 || Math.abs(f.e.getY() - at.y) > 6) {
                continue;
            }
            Vec3 now = f.e.position();
            // the biters will have come closer by then
            Vec3 there = f.bites() && f.after ? now.add(m.body.position().subtract(now).multiply(1, 0, 1).normalize().scale(Math.min(f.gap, 0.9))) : now;
            double d = Math.hypot(there.x - at.x, there.z - at.z), gap = Math.max(0, d - f.e.getBbWidth() / 2);
            if (flees) {
                double w = f.kind.style == Style.TERROR ? 40 : Math.max(3, f.damage());
                v -= w * 4 / (1 + gap) + (f.after ? w * 0.05 * Math.max(0, 16 - gap) : 0);
                if (f.kind.style == Style.ARCHER && f.sees && way != Vec3.ZERO && time() - f.drew < 5 && time() >= f.drew) { // the arrow is about to come: aside
                    Vec3 line = now.subtract(m.body.position()).multiply(1, 0, 1).normalize();
                    v += 5 * side * (line.x * way.z - line.z * way.x);
                }
                continue;
            }
            boolean goal = f == to;
            switch (f.kind.style) {
                case BRAWL, HEAVY, GAZE -> {
                    double keep = (f.kind.style == Style.BRAWL ? 1.7 : 2.3) - (f.e.getBbHeight() < 1.1 ? 0.7 : 0), fear = Math.min(6, f.damage()) * 0.8;
                    v -= gap < keep ? (keep - gap) * fear * 2 : 0;
                    if (goal && ready) {
                        v -= Math.abs(gap - (f.e.getBbHeight() < 1.1 ? 1.7 : 2.5)) * 2.5;
                    } else {
                        v -= gap < 3.2 ? (3.2 - gap) * 1.5 : goal ? (gap - 3.2) * 0.8 : 0;
                    }
                }
                case CREEPER -> {
                    Creeper c = (Creeper) f.e;
                    if (goal && arm() > 0.9F && !m.body.isUsingItem() && c.getSwelling(1) < 0.12F) { // it is lit from three blocks on and then goes on until one is seven away: a blow from the very end of the arm, and off
                        v -= Math.abs(gap - 2.85) * 2;
                    } else {
                        boolean lit = c.getSwellDir() > 0;
                        double keep = lit ? 7.5 : 4.2;
                        v -= gap < keep ? (keep - gap) * (lit ? 5 : 2.5) : goal ? gap - keep : 0;
                    }
                }
                case ARCHER, CASTER -> {
                    if (goal) {
                        v -= Math.max(0, gap - 1.8) * 1.6;
                    }
                    if (f.sees && gap > (m.body.hasEffect(net.minecraft.world.effect.MobEffects.SLOWNESS) ? 4.5 : 3.3) && way != Vec3.ZERO) { // sideways
                        Vec3 line = now.subtract(m.body.position()).multiply(1, 0, 1).normalize();
                        boolean bow = Things.id(f.e.getMainHandItem()).equals("bow");
                        v += (bow ? time() - f.drew < 5 && time() >= f.drew ? goal ? 3 : 1.6 : 0.2 : goal && gap > 5 ? 1.6 : 0.4) * side * (line.x * way.z - line.z * way.x);
                    }
                }
                default -> {}
            }
        }
        if (flees && haven != null) { // to the others, if there are some
            v -= 0.5 * Math.hypot(haven.x - at.x, haven.z - at.z);
        }
        if (stood != null) { // not across the whole land
            double off = Math.hypot(at.x - stood.getX(), at.z - stood.getZ());
            v -= off > 20 ? (off - 20) * (flees ? 0.1 : 0.5) : 0;
        }
        return v;
    }

    /** An enderman that is looked at gets angry: the eyes go down. */
    void eyes() {
        if (calm.isEmpty() || on) {
            return;
        }
        Vec3 eye = m.body.getEyePosition(), look = m.body.getViewVector(1);
        for (LivingEntity e : calm) {
            Vec3 to = e.getEyePosition().subtract(eye);
            double d = to.length();
            if (e.isAlive() && look.dot(to.scale(1 / d)) > 1 - 0.06 / d - 0.002) {
                m.body.setXRot(to.y > 1 && d < 3 ? -60 : 50);
                return;
            }
        }
    }
}
