package io.github.realgrond.dimensionalworld.test;

import io.github.realgrond.dimensionalworld.common.registries.DWDimensions;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.ARGB;
import net.minecraft.world.attribute.AttributeTypes;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeMap;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.timeline.Timeline;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Checks that the mining dimension shows the sky of Overworld tick 12000 at every clock time.
 *
 * <p>The original NeoForge build set {@code fixed_time: 12000}. In 26.2 the look of a time of day
 * comes from timelines. These tests evaluate the same layers that EnvironmentAttributeSystem
 * stacks (attribute default, dimension type constants, plains biome, then each timeline of the
 * dimension type) and compare the mining dimension at several clock times with the vanilla
 * Overworld at tick 12000.
 */
public final class MiningSkyGameTests {
    private static final long SUNSET = 12000L;
    private static final long[] MINING_CLOCK_TIMES = {0L, 1000L, 6000L, 18000L, 23999L, 1_234_567L};

    /** Attributes that follow the real clock in both builds, or exist only in the Overworld. */
    private static final Set<EnvironmentAttribute<?>> NOT_FROZEN = Set.of(
            EnvironmentAttributes.VILLAGER_ACTIVITY,
            EnvironmentAttributes.BABY_VILLAGER_ACTIVITY,
            EnvironmentAttributes.MOON_PHASE,
            EnvironmentAttributes.SURFACE_SLIME_SPAWN_CHANCE,
            EnvironmentAttributes.CAN_PILLAGER_PATROL_SPAWN,
            EnvironmentAttributes.MONSTERS_BURN);

    @GameTest
    public void miningSkyMatchesOverworldSunsetAtAnyTime(GameTestHelper helper) {
        DimensionType overworld = dimensionType(helper, BuiltinDimensionTypes.OVERWORLD);
        DimensionType mining = dimensionType(helper, DWDimensions.INSTANCE.getDIMENSION_TYPE());
        EnvironmentAttributeMap plains = helper.getLevel().registryAccess().lookupOrThrow(Registries.BIOME)
                .getOrThrow(Biomes.PLAINS).value().getAttributes();

        Set<EnvironmentAttribute<?>> attributes = new LinkedHashSet<>();
        for (DimensionType type : List.of(overworld, mining)) {
            attributes.addAll(type.attributes().keySet());
            type.timelines().forEach(t -> attributes.addAll(t.value().attributes()));
        }
        attributes.removeAll(NOT_FROZEN);

        List<String> mismatches = new ArrayList<>();
        for (EnvironmentAttribute<?> attribute : attributes) {
            if (isRuleOnly(attribute)) {
                continue;
            }
            Object expected = resolve(overworld, plains, attribute, SUNSET);
            for (long ticks : MINING_CLOCK_TIMES) {
                Object actual = resolve(mining, plains, attribute, ticks);
                if (!same(attribute, expected, actual)) {
                    mismatches.add(attribute + " at clock " + ticks + ": expected " + describe(expected) + " got " + describe(actual));
                }
            }
        }
        helper.assertTrue(mismatches.isEmpty(), "Mining sky differs from Overworld tick 12000:\n" + String.join("\n", mismatches));
        helper.succeed();
    }

    /** The original's fixed time made Level.isDay() false: full sky light, and monsters never burn. */
    @GameTest
    public void miningSkyLightIsFullAndMonstersDoNotBurn(GameTestHelper helper) {
        DimensionType mining = dimensionType(helper, DWDimensions.INSTANCE.getDIMENSION_TYPE());
        EnvironmentAttributeMap plains = helper.getLevel().registryAccess().lookupOrThrow(Registries.BIOME)
                .getOrThrow(Biomes.PLAINS).value().getAttributes();
        helper.assertTrue(mining.hasFixedTime(), "Mining dimension type must keep has_fixed_time");
        for (long ticks : MINING_CLOCK_TIMES) {
            float skyLight = resolve(mining, plains, EnvironmentAttributes.SKY_LIGHT_LEVEL, ticks);
            // Level.updateSkyBrightness: skyDarken = (int)(15 - sky_light_level). The original had 0.
            helper.assertTrue((int) (15.0F - skyLight) == 0, "Sky darken must be 0 at clock " + ticks + ", sky light " + skyLight);
            helper.assertTrue(!resolve(mining, plains, EnvironmentAttributes.MONSTERS_BURN, ticks),
                    "Monsters must not burn at clock " + ticks);
            // Moon phase still follows the real clock, as DimensionType.moonPhase(dayTime) did in 1.21.1.
            helper.assertTrue(resolve(mining, plains, EnvironmentAttributes.MOON_PHASE, ticks)
                            == resolve(dimensionType(helper, BuiltinDimensionTypes.OVERWORLD), plains, EnvironmentAttributes.MOON_PHASE, ticks),
                    "Moon phase should follow the Overworld clock at " + ticks);
        }
        helper.succeed();
    }

    /** Upstream: has_raids false, piglin_safe true, natural true, bed_works false, respawn_anchor_works false, ultrawarm false. */
    @GameTest
    public void miningDimensionRulesMatchOriginal(GameTestHelper helper) {
        DimensionType mining = dimensionType(helper, DWDimensions.INSTANCE.getDIMENSION_TYPE());
        EnvironmentAttributeMap none = EnvironmentAttributeMap.EMPTY;
        helper.assertTrue(!resolve(mining, none, EnvironmentAttributes.CAN_START_RAID, 0L), "Raids must not start (has_raids false)");
        helper.assertTrue(!resolve(mining, none, EnvironmentAttributes.PIGLINS_ZOMBIFY, 0L), "Piglins must not zombify (piglin_safe true)");
        helper.assertTrue(resolve(mining, none, EnvironmentAttributes.NETHER_PORTAL_SPAWNS_PIGLINS, 0L), "Nether portals spawn piglins (natural true)");
        helper.assertTrue(!resolve(mining, none, EnvironmentAttributes.RESPAWN_ANCHOR_WORKS, 0L), "Respawn anchors must not work");
        helper.assertTrue(!resolve(mining, none, EnvironmentAttributes.WATER_EVAPORATES, 0L), "Water must not evaporate (ultrawarm false)");
        helper.assertTrue(!resolve(mining, none, EnvironmentAttributes.FAST_LAVA, 0L), "Lava must flow normally (ultrawarm false)");
        var bed = resolve(mining, none, EnvironmentAttributes.BED_RULE, 0L);
        helper.assertTrue(bed.explodes(), "Beds must explode (bed_works false)");
        helper.assertTrue(mining.ambientLight() == 1.0F && mining.hasSkyLight() && !mining.hasCeiling()
                        && mining.coordinateScale() == 1.0 && mining.logicalHeight() == 256 && mining.minY() == -64 && mining.height() == 256
                        && mining.monsterSpawnBlockLightLimit() == 0 && mining.defaultClock().isPresent(),
                "Dimension type fields must match the original");
        helper.succeed();
    }

    private static boolean isRuleOnly(EnvironmentAttribute<?> attribute) {
        // Constant gameplay rules that intentionally differ from the Overworld; checked in miningDimensionRulesMatchOriginal.
        return attribute == EnvironmentAttributes.BED_RULE
                || attribute == EnvironmentAttributes.NETHER_PORTAL_SPAWNS_PIGLINS
                || attribute == EnvironmentAttributes.PIGLINS_ZOMBIFY
                || attribute == EnvironmentAttributes.CAN_START_RAID;
    }

    private static DimensionType dimensionType(GameTestHelper helper, net.minecraft.resources.ResourceKey<DimensionType> key) {
        return helper.getLevel().registryAccess().lookupOrThrow(Registries.DIMENSION_TYPE).getOrThrow(key).value();
    }

    /** Mirrors EnvironmentAttributeSystem's non-weather layers for one position-independent sample. */
    static <V> V resolve(DimensionType type, EnvironmentAttributeMap biome, EnvironmentAttribute<V> attribute, long clockTicks) {
        V value = attribute.defaultValue();
        value = type.attributes().applyModifier(attribute, value);
        value = biome.applyModifier(attribute, value);
        for (Holder<Timeline> timeline : type.timelines()) {
            if (timeline.value().attributes().contains(attribute)) {
                value = timeline.value().createTrackSampler(attribute, clock -> clockTicks).applyTimeBased(value, 0);
            }
        }
        return attribute.sanitizeValue(value);
    }

    private static boolean same(EnvironmentAttribute<?> attribute, Object a, Object b) {
        var type = attribute.type();
        if (type == AttributeTypes.FLOAT || type == AttributeTypes.ANGLE_DEGREES) {
            return Math.abs((Float) a - (Float) b) < 1.0E-3F;
        }
        if (type == AttributeTypes.RGB_COLOR || type == AttributeTypes.ARGB_COLOR) {
            int x = (Integer) a, y = (Integer) b;
            return Math.abs(ARGB.alpha(x) - ARGB.alpha(y)) <= 1 && Math.abs(ARGB.red(x) - ARGB.red(y)) <= 1
                    && Math.abs(ARGB.green(x) - ARGB.green(y)) <= 1 && Math.abs(ARGB.blue(x) - ARGB.blue(y)) <= 1;
        }
        return a.equals(b);
    }

    private static String describe(Object value) {
        return value instanceof Integer i ? String.format("#%08x", i) : String.valueOf(value);
    }
}
