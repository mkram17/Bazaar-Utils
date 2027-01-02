package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.OnRepoReady;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.repolib.api.RepoAPI;
import tech.thatgravyboat.repolib.api.RepoStatus;
import tech.thatgravyboat.skyblockapi.api.data.SkyBlockCategory;
import tech.thatgravyboat.skyblockapi.api.datatype.DataTypeItemStackKt;
import tech.thatgravyboat.skyblockapi.api.datatype.DataTypes;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.hypixel.HypixelJoinEvent;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.repo.apis.SkyBlockItemsRepo;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

@NullMarked
@BazaarUtilsModule
public final class ItemsRepo implements OnRepoReady {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ItemsRepo.class);

    private static final Map<String, ItemStackTemplate> RESOLVED_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile List<ItemStack> SKYBLOCK_ITEMS_CACHE = List.of();
    private static volatile boolean SKYBLOCK_REPO_READY = false;
    private static volatile boolean IN_HYPIXEL_SESSION = false;

    @Subscription
    private void onHypixelJoin(HypixelJoinEvent event) {
        IN_HYPIXEL_SESSION = true;
        buildSkyBlockItemsCache();
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(ServerDisconnectEvent event) {
        IN_HYPIXEL_SESSION = false;
    }

    @Override
    public void onRepoReady(RepoStatus status) {
        TickScheduler.schedule(1, ItemsRepo::buildSkyBlockItemsCache);
    }

    /**
     * Typed representation of an {@code @ItemTag} value.
     */
    public sealed interface ItemFilter
            permits ItemFilter.All,
            ItemFilter.VanillaTag,
            ItemFilter.SkyBlockCategory,
            ItemFilter.SkyBlockBazaar {

        /** No filter — returns every vanilla + SkyBlock item. */
        record All() implements ItemFilter {}

        /**
         * Filters vanilla items by a Minecraft item tag.
         * Examples: {@code minecraft:logs}, {@code c:ores}
         */
        record VanillaTag(Identifier tagId) implements ItemFilter {}

        /**
         * Filters SkyBlock items by their {@link SkyBlockCategory}.
         * Example: {@code skyblock:SWORD}
         */
        record SkyBlockCategory(String category) implements ItemFilter {}

        /**
         * Filters SkyBlock items to those tradeable on the Bazaar —
         * Annotation value: {@code "skyblock:bazaar"}
         */
        record SkyBlockBazaar() implements ItemFilter {}

        /**
         * Parses a raw {@code @ItemTag} annotation value into a typed filter.
         * Never returns {@code null}.
         */
        static ItemFilter parse(@Nullable String raw) {
            if (raw == null || raw.isBlank()) return new All();

            String normalized = raw.contains(":") ? raw : "minecraft:" + raw;
            Identifier id = Identifier.tryParse(normalized);
            if (id == null) {
                LOG.warn("Unparseable tag value '{}', falling back to All", raw);

                return new All();
            }

            return switch (id.getNamespace()) {
                case "skyblock" -> switch (id.getPath()) {
                    case "bazaar" -> new SkyBlockBazaar();
                    default -> new SkyBlockCategory(id.getPath().toUpperCase(Locale.ROOT));
                };
                default -> new VanillaTag(id);
            };
        }
    }

    // 26.1 doesn't bind default components onto item holders until a world/session is joined;
    // constructing an ItemStack off repo data before that throws "Components not bound yet"
    // out of Holder.Reference#components
    public static void buildSkyBlockItemsCache() {
        if (!IN_HYPIXEL_SESSION || !OnRepoReady.isReady()) return;

        SKYBLOCK_ITEMS_CACHE = buildSkyBlockItems();
        SKYBLOCK_REPO_READY = true;

        LOG.info("SkyBlock items cache built — {} items", SKYBLOCK_ITEMS_CACHE.size());
    }

    public static boolean isReady() {
        return SKYBLOCK_REPO_READY;
    }

    public static boolean isInHypixelSession() {
        return IN_HYPIXEL_SESSION;
    }

    public static int resolvedCacheSize() {
        return RESOLVED_CACHE.size();
    }

    /**
     * Resolves a persisted ID string back to an {@link ItemStack}.
     * Tries SkyBlock first (if ready), then falls back to the vanilla registry.
     */
    public static @Nullable ItemStack resolve(String rawId) {
        ItemStackTemplate template = resolveTemplate(rawId);

        return template != null ? template.create() : null;
    }

    public static @Nullable ItemStackTemplate resolveTemplate(@Nullable String rawId) {
        if (rawId == null || rawId.isEmpty()) return null;

        ItemStackTemplate cached = RESOLVED_CACHE.get(rawId);
        if (cached != null) return cached;

        return RESOLVED_CACHE.computeIfAbsent(rawId, id -> {
            if (SKYBLOCK_REPO_READY) {
                ItemStack result = SkyBlockItemsRepo.INSTANCE.getItemStack(id);
                if (result != null) return ItemStackTemplate.fromNonEmptyStack(result);
            }

            return resolveVanillaTemplate(id);
        });
    }

    /**
     * Returns the canonical string ID to persist for a chosen {@link ItemStack}.
     * SkyBlock stacks use their Hypixel item ID ({@code "HYPERION"});
     * vanilla stacks use their registry key ({@code "minecraft:diamond"}).
     */
    public static String identify(ItemStack stack) {
        if (SKYBLOCK_REPO_READY) {
            String sbId = DataTypeItemStackKt.getData(stack, DataTypes.INSTANCE.getID());
            if (sbId != null) return sbId;
        }

        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    /** Returns all items (no filter). */
    public static List<ItemStack> getItems() {
        return getItems(new ItemFilter.All());
    }

    /** Returns all items matching a raw {@code @ItemTag} annotation value. */
    public static List<ItemStack> getItems(@Nullable String filterRaw) {
        return getItems(ItemFilter.parse(filterRaw));
    }

    /** Returns all items matching a pre-parsed {@link ItemFilter}. */
    public static List<ItemStack> getItems(ItemFilter filter) {
        return switch (filter) {
            case ItemFilter.All ignored -> {
                List<ItemStack> vanilla = getVanillaItems(null);
                if (!SKYBLOCK_REPO_READY) {
                    yield vanilla;
                }

                yield Stream.concat(vanilla.stream(), skyBlockItems().stream().map(ItemStack::copy)).toList();
            }

            case ItemFilter.VanillaTag(Identifier tagId) -> getVanillaItems(tagId);

            case ItemFilter.SkyBlockCategory(String category) -> {
                if (!SKYBLOCK_REPO_READY) {
                    yield List.of();
                }

                yield getSkyBlockByCategory(category);
            }

            case ItemFilter.SkyBlockBazaar ignored -> {
                if (!SKYBLOCK_REPO_READY) {
                    yield List.of();
                }

                yield getSkyBlockBazaarItems();
            }
        };
    }

    private static @Nullable ItemStackTemplate resolveVanillaTemplate(String id) {
        Identifier identifier = Identifier.tryParse(id);
        if (identifier == null) return null;

        return BuiltInRegistries.ITEM.getOptional(identifier)
                .map(ItemStackTemplate::new)
                .orElse(null);
    }

    private static List<ItemStack> getVanillaItems(@Nullable Identifier tagId) {
        Stream<Item> items = BuiltInRegistries.ITEM.stream();

        if (tagId != null) {
            TagKey<Item> tagKey = TagKey.create(Registries.ITEM, tagId);
            items = items.filter(item -> BuiltInRegistries.ITEM.wrapAsHolder(item).is(tagKey));
        }

        return items.map(ItemStack::new).toList();
    }

    /** Returns the live SkyBlock items list, building it on first call if needed. */
    private static List<ItemStack> skyBlockItems() {
        List<ItemStack> cached = SKYBLOCK_ITEMS_CACHE;

        return cached.isEmpty() ? buildSkyBlockItems() : cached;
    }

    private static List<ItemStack> getSkyBlockByCategory(String category) {
        SkyBlockCategory target = SkyBlockCategory.Companion.create(category, true);

        return skyBlockItems().stream()
                .filter(stack -> {
                    SkyBlockCategory stackCategory = DataTypeItemStackKt.getData(stack, DataTypes.INSTANCE.getCATEGORY());

                    return stackCategory != null && target.equals(stackCategory, false);
                })
                .map(ItemStack::copy)
                .toList();
    }

    /**
     * Filters SkyBlock items to those tradeable on the Bazaar.
     */
    private static List<ItemStack> getSkyBlockBazaarItems() {
        BazaarConversions.ensureLoaded();
        Map<String, String> conversions = BazaarConversions.getNameToProductIdCache();
        if (conversions.isEmpty()) {
            LOG.warn("Conversions cache empty — check BazaarConversions/updater init");

            return List.of();
        }

        return skyBlockItems().stream()
                .filter(stack -> conversions.containsKey(Util.stripFormatCodes(stack.getHoverName().getString()).toLowerCase(Locale.ROOT)))
                .map(ItemStack::copy)
                .toList();
    }

    private static List<ItemStack> buildSkyBlockItems() {
        return RepoAPI.items().items().keySet().stream()
                .map(SkyBlockItemsRepo.INSTANCE::getItemStack)
                .filter(Objects::nonNull)
                .toList();
    }
}
