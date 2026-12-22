import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagLoader;
import net.minecraft.util.Util;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.HoneycombItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.WeatheringCopper;
import net.minecraft.world.level.block.entity.FuelValues;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Emits facts that 26.2 exposes only through its Java code, not through data-generator JSON.
 *
 * <p>This is an offline knowledge-generation helper. It does not start a Minecraft server,
 * accept an EULA, open a world, or touch a plugin runtime.</p>
 */
@SuppressWarnings("unchecked")
public final class VanillaProbe {
    private VanillaProbe() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("usage: VanillaProbe <serverJarOnClasspathUnused> <output.json>");
            System.exit(2);
        }
        Path output = Path.of(args[1]);
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();

        Map<String, Object> out = new LinkedHashMap<>();
        try (var resources = new MultiPackResourceManager(PackType.SERVER_DATA,
                List.of(ServerPacksSource.createVanillaPackSource()))) {
            RegistryAccess.Frozen staticAccess = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
            List<net.minecraft.core.Registry.PendingTags<?>> pendingStaticTags =
                    TagLoader.loadTagsForExistingRegistries(resources, staticAccess);
            pendingStaticTags.forEach(p -> p.apply());

            List<HolderLookup.RegistryLookup<?>> base = new ArrayList<>();
            staticAccess.registries().forEach(e -> base.add((HolderLookup.RegistryLookup<?>) (HolderLookup.RegistryLookup) e.value()));
            RegistryAccess.Frozen dynamic = RegistryDataLoader.load(
                    resources, base, RegistryDataLoader.SYNCHRONIZED_REGISTRIES, Util.backgroundExecutor()).join();
            HolderLookup.Provider lookup = HolderLookup.Provider.create(
                    java.util.stream.Stream.concat(staticAccess.listRegistries(), dynamic.listRegistries()));

            List<net.minecraft.core.component.DataComponentInitializers.PendingComponents<?>> pendingComponents =
                    BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup);
            pendingComponents.forEach(p -> p.apply());
            if (!CreativeModeTabs.tryRebuildTabContents(FeatureFlags.DEFAULT_FLAGS, true, lookup)) {
                throw new IllegalStateException("creative tabs did not rebuild");
            }

            out.put("minecraftVersion", SharedConstants.getCurrentVersion().name());
            out.put("dataVersion", SharedConstants.getCurrentVersion().dataVersion().version());
            out.put("creativeTabs", creativeTabs());
            out.put("itemClasses", itemClasses());
            out.put("itemUseOverrides", itemUseOverrides());
            out.put("blockItems", blockItems());
            out.put("blockClasses", blockClasses());
            out.put("blockFlags", blockFlags());
            out.put("burnableBlocks", burnableBlocks());
            out.put("fallingBlocks", fallingBlocks());
            out.put("copperChain", copperChain());
            out.put("strippables", strippables());
            out.put("fuelTicks", fuelTicks(lookup));
            out.put("harvest", harvest());
        }
        Files.createDirectories(output.toAbsolutePath().getParent());
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        Files.writeString(output, gson.toJson(out) + "\n");
        System.out.println("Wrote " + output.toAbsolutePath() + " (" + Files.size(output) + " bytes)");
    }

    private static Map<String, List<String>> creativeTabs() {
        Map<String, List<String>> tabs = new LinkedHashMap<>();
        for (CreativeModeTab tab : CreativeModeTabs.tabs()) {
            Identifier key = BuiltInRegistries.CREATIVE_MODE_TAB.getKey(tab);
            if (key == null) continue;
            List<String> items = new ArrayList<>();
            java.util.Set<String> seen = new java.util.LinkedHashSet<>();
            for (ItemStack stack : tab.getDisplayItems()) {
                Identifier itemKey = BuiltInRegistries.ITEM.getKey(stack.getItem());
                if (itemKey != null && seen.add(itemKey.toString())) items.add(itemKey.toString());
            }
            tabs.put(key.toString(), items);
        }
        return tabs;
    }

    private static Map<String, String> itemClasses() {
        Map<String, String> out = new TreeMap<>();
        BuiltInRegistries.ITEM.keySet().forEach(id -> {
            Item item = BuiltInRegistries.ITEM.getValue(id);
            out.put(id.toString(), item.getClass().getSimpleName());
        });
        return out;
    }

    private static Map<String, Map<String, Boolean>> itemUseOverrides() {
        Map<String, Map<String, Boolean>> out = new TreeMap<>();
        BuiltInRegistries.ITEM.keySet().forEach(id -> {
            Item item = BuiltInRegistries.ITEM.getValue(id);
            Class<?> c = item.getClass();
            boolean blockItem = item instanceof BlockItem;
            Map<String, Boolean> f = new LinkedHashMap<>();
            // A BlockItem's use/useOn overrides are placement variants (lily pad,
            // frogspawn, cocoa, bed, banner, ...); the user's definition says
            // placement-only is not "use". Non-block items may use/useOn for real.
            f.put("use", !blockItem && declaresBehaviorOverride(c, "use", net.minecraft.world.level.Level.class,
                    net.minecraft.world.entity.player.Player.class, net.minecraft.world.InteractionHand.class));
            f.put("useOn", !blockItem && declaresBehaviorOverride(c, "useOn",
                    net.minecraft.world.item.context.UseOnContext.class));
            out.put(id.toString(), f);
        });
        return out;
    }

    /**
     * True only when the item's own class hierarchy overrides Item.use or Item.useOn.
     * The base Item methods are default PASS/placement hooks that every item inherits,
     * and BlockItem.useOn is ordinary block placement (not an item "use"). Walking
     * past them previously marked all 1434 items as usable.
     */
    private static boolean declaresBehaviorOverride(Class<?> from, String name, Class<?>... types) {
        for (Class<?> c = from; c != null && c != Object.class; c = c.getSuperclass()) {
            if (c == Item.class || c == BlockItem.class) return false;
            try {
                c.getDeclaredMethod(name, types);
                return true;
            } catch (NoSuchMethodException ignored) {
                // Continue up the hierarchy.
            }
        }
        return false;
    }

    private static Map<String, String> blockItems() {
        Map<String, String> out = new TreeMap<>();
        BuiltInRegistries.ITEM.keySet().forEach(id -> {
            Item item = BuiltInRegistries.ITEM.getValue(id);
            if (item instanceof BlockItem bi) {
                Identifier blockId = BuiltInRegistries.BLOCK.getKey(bi.getBlock());
                if (blockId != null) out.put(id.toString(), blockId.toString());
            }
        });
        return out;
    }

    private static Map<String, String> blockClasses() {
        Map<String, String> out = new TreeMap<>();
        BuiltInRegistries.BLOCK.keySet().forEach(id -> {
            Block block = BuiltInRegistries.BLOCK.getValue(id);
            out.put(id.toString(), block.getClass().getSimpleName());
        });
        return out;
    }

    private static Map<String, Map<String, Boolean>> blockFlags() {
        Map<String, Map<String, Boolean>> out = new TreeMap<>();
        BuiltInRegistries.BLOCK.keySet().forEach(id -> {
            BlockState state = BuiltInRegistries.BLOCK.getValue(id).defaultBlockState();
            Map<String, Boolean> f = new LinkedHashMap<>();
            f.put("canOcclude", state.canOcclude());
            f.put("solidRender", state.isSolidRender());
            f.put("propagatesSkylightDown", state.propagatesSkylightDown());
            f.put("requiresCorrectToolForDrops", state.requiresCorrectToolForDrops());
            f.put("randomlyTicking", state.isRandomlyTicking());
            out.put(id.toString(), f);
        });
        return out;
    }

    private static List<String> burnableBlocks() throws Exception {
        FireBlock fire = (FireBlock) Blocks.FIRE;
        Method canBurn = FireBlock.class.getDeclaredMethod("canBurn", BlockState.class);
        canBurn.setAccessible(true);
        List<String> out = new ArrayList<>();
        BuiltInRegistries.BLOCK.keySet().forEach(id -> {
            try {
                BlockState state = BuiltInRegistries.BLOCK.getValue(id).defaultBlockState();
                if ((boolean) canBurn.invoke(fire, state)) out.add(id.toString());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        });
        return out;
    }

    private static List<String> fallingBlocks() {
        List<String> out = new ArrayList<>();
        BuiltInRegistries.BLOCK.keySet().forEach(id -> {
            if (BuiltInRegistries.BLOCK.getValue(id) instanceof FallingBlock) out.add(id.toString());
        });
        return out;
    }

    private static Map<String, Map<String, Object>> copperChain() {
        Map<String, Map<String, Object>> out = new TreeMap<>();
        BuiltInRegistries.BLOCK.keySet().forEach(id -> {
            Block block = BuiltInRegistries.BLOCK.getValue(id);
            Block unwaxed = HoneycombItem.WAX_OFF_BY_BLOCK.get().get(block);
            boolean waxed = unwaxed != null;
            boolean copper = waxed || block instanceof WeatheringCopper || HoneycombItem.WAXABLES.get().containsKey(block);
            if (!copper) return;
            Block base = waxed ? unwaxed : block;
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("waxed", waxed);
            f.put("canOxidize", !waxed && WeatheringCopper.getNext(base).isPresent());
            f.put("unwaxed", BuiltInRegistries.BLOCK.getKey(base).toString());
            WeatheringCopper.getNext(base).ifPresent(next -> f.put("next", BuiltInRegistries.BLOCK.getKey(next).toString()));
            out.put(id.toString(), f);
        });
        return out;
    }

    private static Map<String, String> strippables() {
        try {
            Field field = AxeItem.class.getDeclaredField("STRIPPABLES");
            field.setAccessible(true);
            Map<Block, Block> map = (Map<Block, Block>) field.get(null);
            Map<String, String> out = new TreeMap<>();
            map.forEach((from, to) -> out.put(BuiltInRegistries.BLOCK.getKey(from).toString(),
                    BuiltInRegistries.BLOCK.getKey(to).toString()));
            return out;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("cannot read AxeItem.STRIPPABLES", e);
        }
    }

    private static Map<String, Integer> fuelTicks(HolderLookup.Provider lookup) {
        FuelValues fuel = FuelValues.vanillaBurnTimes(lookup, FeatureFlags.DEFAULT_FLAGS);
        Map<String, Integer> out = new TreeMap<>();
        BuiltInRegistries.ITEM.keySet().forEach(id -> {
            ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.getValue(id));
            int ticks = fuel.burnDuration(stack);
            if (ticks > 0) out.put(id.toString(), ticks);
        });
        return out;
    }

    private static Map<String, Object> harvest() {
        Map<String, List<String>> faster = new TreeMap<>();
        Map<String, List<String>> required = new TreeMap<>();
        List<String> tools = new ArrayList<>();
        BuiltInRegistries.ITEM.keySet().forEach(id -> {
            Item item = BuiltInRegistries.ITEM.getValue(id);
            ItemStack stack = new ItemStack(item);
            var tool = stack.get(net.minecraft.core.component.DataComponents.TOOL);
            if (tool == null) return;
            tools.add(id.toString());
            List<String> fast = new ArrayList<>();
            List<String> req = new ArrayList<>();
            BuiltInRegistries.ITEM.keySet().forEach(otherId -> {
                Item other = BuiltInRegistries.ITEM.getValue(otherId);
                if (!(other instanceof BlockItem bi)) return;
                BlockState state = bi.getBlock().defaultBlockState();
                if (stack.getDestroySpeed(state) > 1.0F) fast.add(otherId.toString());
                if (state.requiresCorrectToolForDrops() && stack.isCorrectToolForDrops(state)) req.add(otherId.toString());
            });
            faster.put(id.toString(), fast);
            required.put(id.toString(), req);
        });
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tools", tools);
        out.put("faster", faster);
        out.put("required", required);
        return out;
    }
}
