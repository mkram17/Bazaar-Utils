package com.github.mkram17.bazaarutils.lang;

import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.features.chat.UselessBazaarNotificationsRemover;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.RestrictionFeature;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.RestrictionTarget;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.NumericRestrictBy;
import com.github.mkram17.bazaarutils.features.gui.overlays.UserOrdersOverlay;
import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.assertions.LangAssertions;
import com.github.mkram17.bazaarutils.utils.bazaar.BazaarChatCommand;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;
import com.github.mkram17.bazaarutils.utils.bazaar.SignInputHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.AudioSource;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import com.github.mkram17.bazaarutils.utils.update.UpdateChannel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulconfig.api.annotations.Category;
import com.teamresourceful.resourcefulconfig.api.annotations.Comment;
import com.teamresourceful.resourcefulconfig.api.annotations.Config;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigButton;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigEntry;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigInfo;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigObject;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigOption;
import com.teamresourceful.resourcefulconfig.api.types.info.TooltipProvider;
import com.teamresourceful.resourcefulconfig.api.types.info.Translatable;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("en_us.json5 lang integrity")
class EnUsLangIntegrityTest {
    private static final Set<Class<?>> NON_TRANSLATABLE_ENUM_ALLOWLIST = Set.of(
            UselessBazaarNotificationsRemover.TransientBazaarMessages.class
    );

    private static final List<Class<? extends Enum<?>>> TRANSLATABLE_ENUMS = List.of(
            UpdateChannel.class,
            SlotHighlight.HighlightStyle.class,
            ModifyIndicator.class,
            AudioSource.class,
            RestrictionFeature.class,
            RestrictionTarget.class,
            NumericRestrictBy.class,
            UserOrdersOverlay.Side.class,
            NotificationBusType.class,
            OrderNotificationTopic.class,
            BazaarChatCommand.class,
            PlayerAccountUpgrades.BazaarFlipper.class,
            PricingPosition.class,
            SignInputHelper.TransactionAmount.AmountStrategy.class
    );

    private static final Set<String> NON_ANNOTATION_PLAIN_KEYS = Set.of(
            "modmenu.nameTranslation.bazaarutils",
            "modmenu.descriptionTranslation.bazaarutils",
            "key.category.bazaarutils.main",
            "key.bazaarutils.pick_up_stash",
            "bazaarutils.ui.selector.search",
            "bazaarutils.ui.selector.select",
            "bazaarutils.ui.selector.no_results",
            "bazaarutils.ui.selector.preview_sound",
            "bazaarutils.ui.selector.stop_preview",
            "bazaarutils.config.general.reset.confirm.title",
            "bazaarutils.config.general.reset.confirm.message"
    );

    private record ConfigKeyScan(Set<String> referenced, List<String> violations) {}

    private static ConfigKeyScan configKeyScan;

    @BeforeAll
    static void bootstrapMinecraft() {
        MinecraftTestSupport.bootstrap();
        configKeyScan = scanConfigTree(BUConfig.class);
    }

    @Test
    @DisplayName("parses cleanly via owo NestedLangHandler and resolves all internal translate refs")
    void parsesAndResolvesInternalRefs() {
        assertFalse(LangAssertions.enUsEntries().isEmpty());
        LangAssertions.assertAllInternalTranslateRefsResolve();
    }

    @Test
    @DisplayName("resolves all ResourcefulConfig annotations and enforces enum Translatable coverage")
    void validatesConfigTree() {
        assertFalse(configKeyScan.referenced().isEmpty());
        assertEquals(
                List.of(),
                configKeyScan.violations(),
                () -> "Config lang integrity violations:\n- " + String.join("\n- ", configKeyScan.violations()));
    }

    @ParameterizedTest(name = "locale={0}")
    @ValueSource(strings = {"", "tr-TR"})
    @DisplayName("resolves all Translatable enums cleanly, including Turkish locale independence")
    void validatesAllTranslatableEnums(String localeTag) {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(localeTag.isEmpty() ? Locale.ROOT : Locale.forLanguageTag(localeTag));
            for (Class<? extends Enum<?>> enumType : TRANSLATABLE_ENUMS) {
                assertTrue(
                        Translatable.class.isAssignableFrom(enumType),
                        () -> enumType.getName() + " must implement Translatable");
                for (Enum<?> constant : enumType.getEnumConstants()) {
                    Translatable translatable = (Translatable) constant;
                    LangAssertions.assertResolves(translatable);
                    if (constant instanceof TooltipProvider provider) {
                        Component tooltip = provider.getTooltip();
                        if (tooltip != null && tooltip.getContents() instanceof TranslatableContents contents) {
                            LangAssertions.assertHasKey(contents.getKey());
                        }
                    }
                }
            }
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    @DisplayName("resolves all non-annotation keys (ModMenu, keybinds, UI selector, reset confirm)")
    void validatesNonAnnotationKeys() {
        for (String key : NON_ANNOTATION_PLAIN_KEYS) {
            LangAssertions.assertHasPlainKey(key);
        }
    }

    @Test
    @DisplayName("guards rich bazaarutils.ref.* arrays against root color clobbering")
    void guardsRefArraysAgainstRootStyleClobber() {
        Map<String, JsonElement> entries = LangAssertions.enUsEntries();
        long refCount = 0;
        for (Map.Entry<String, JsonElement> entry : entries.entrySet()) {
            if (!entry.getKey().startsWith("bazaarutils.ref.")) {
                continue;
            }

            refCount++;
            assertTrue(
                    entry.getValue().isJsonArray(),
                    () -> "Ref entry \"" + entry.getKey() + "\" must be a JSON array");
            JsonArray array = entry.getValue().getAsJsonArray();
            assertFalse(array.isEmpty(), () -> "Ref entry \"" + entry.getKey() + "\" must not be empty");
            JsonElement first = array.get(0);
            boolean firstIsEmptyString = first.isJsonPrimitive()
                    && first.getAsJsonPrimitive().isString()
                    && first.getAsString().isEmpty();
            if (!firstIsEmptyString && first.isJsonObject()) {
                JsonObject obj = first.getAsJsonObject();
                assertFalse(
                        obj.has("color") || obj.has("bold") || obj.has("italic") || obj.has("hover_event") || obj.has("click_event"),
                        () -> "Styled ref entry \"" + entry.getKey() + "\" must start with \"\" to prevent root style clobbering");
            }
        }

        assertTrue(refCount > 0, "Expected at least one bazaarutils.ref.* entry");
    }

    @Test
    @DisplayName("contains zero orphan keys in en_us.json5")
    void containsZeroOrphanKeys() {
        Map<String, JsonElement> entries = LangAssertions.enUsEntries();
        Set<String> referenced = new TreeSet<>(NON_ANNOTATION_PLAIN_KEYS);
        referenced.addAll(configKeyScan.referenced());

        for (Class<? extends Enum<?>> enumType : TRANSLATABLE_ENUMS) {
            for (Enum<?> constant : enumType.getEnumConstants()) {
                referenced.add(((Translatable) constant).getTranslationKey());
                if (constant instanceof TooltipProvider provider) {
                    Component tooltip = provider.getTooltip();
                    if (tooltip != null && tooltip.getContents() instanceof TranslatableContents contents) {
                        referenced.add(contents.getKey());
                    }
                }
            }
        }

        // Compute transitive closure of internal {"translate": "..."} references
        Deque<String> queue = new ArrayDeque<>(referenced);
        while (!queue.isEmpty()) {
            String key = queue.removeFirst();
            JsonElement value = entries.get(key);
            if (value == null) {
                continue;
            }

            for (String ref : LangAssertions.extractTranslateRefs(value)) {
                if (ref.startsWith("bazaarutils.") && referenced.add(ref)) {
                    queue.addLast(ref);
                }
            }
        }

        Set<String> orphans = new TreeSet<>(entries.keySet());
        orphans.removeAll(referenced);
        assertEquals(Set.of(), orphans, () -> "Orphan keys found in en_us.json5: " + orphans);
    }

    // ── Reflective Config Walker ──────────────────────────────────────────

    private static ConfigKeyScan scanConfigTree(@NotNull Class<?> rootConfigClass) {
        Map<String, JsonElement> entries = LangAssertions.enUsEntries();
        Set<String> referenced = new TreeSet<>();
        List<String> violations = new ArrayList<>();
        Set<Class<?>> visited = new HashSet<>();
        scanConfigClass(rootConfigClass, entries, referenced, violations, visited);

        return new ConfigKeyScan(
                Collections.unmodifiableSet(referenced),
                List.copyOf(violations)
        );
    }

    private static void scanConfigClass(
            @NotNull Class<?> configClass,
            @NotNull Map<String, JsonElement> entries,
            @NotNull Set<String> referenced,
            @NotNull List<String> violations,
            @NotNull Set<Class<?>> visited
    ) {
        if (!visited.add(configClass)) {
            return;
        }

        if (configClass.isAnnotationPresent(ConfigOption.Hidden.class)) {
            return;
        }

        ConfigInfo info = configClass.getAnnotation(ConfigInfo.class);
        if (info != null) {
            if (!info.titleTranslation().isBlank()) {
                recordPlainKey(info.titleTranslation(), entries, referenced, violations);
            }

            if (!info.descriptionTranslation().isBlank()) {
                recordKey(info.descriptionTranslation(), entries, referenced, violations);
            }

            for (ConfigInfo.Link link : info.links()) {
                if (!link.textTranslation().isBlank()) {
                    recordPlainKey(link.textTranslation(), entries, referenced, violations);
                }
            }
        }

        for (Field field : configClass.getDeclaredFields()) {
            String fieldRef = configClass.getSimpleName() + "." + field.getName();
            ConfigOption.Separator separator = field.getAnnotation(ConfigOption.Separator.class);
            ConfigEntry entry = field.getAnnotation(ConfigEntry.class);
            if (separator != null) {
                if (field.isAnnotationPresent(ConfigOption.Hidden.class)) {
                    violations.add("@ConfigOption.Separator must live on the first real field, not a hidden dummy field: " + fieldRef);
                }

                if (separator.value().isBlank()) {
                    violations.add("Blank @ConfigOption.Separator value on " + fieldRef);
                } else {
                    if (!separator.value().endsWith(".separator.label")) {
                        violations.add("@ConfigOption.Separator value must end with \".separator.label\" on "
                                + fieldRef + ", got: " + separator.value());
                    }

                    if (separator.value().equals(entry != null ? entry.translation() : "")) {
                        violations.add("@ConfigOption.Separator value must not reuse its field's @ConfigEntry translation on "
                                + fieldRef + ": " + separator.value());
                    }

                    recordPlainKey(separator.value(), entries, referenced, violations);
                }

                if (!separator.description().isBlank()) {
                    if (!separator.description().endsWith(".separator.hint")) {
                        violations.add("@ConfigOption.Separator description must end with \".separator.hint\" on "
                                + fieldRef + ", got: " + separator.description());
                    }

                    recordKey(separator.description(), entries, referenced, violations);
                }
            }

            ConfigButton button = field.getAnnotation(ConfigButton.class);
            if (button != null) {
                if (button.title().isBlank()) {
                    violations.add("Blank @ConfigButton title on " + fieldRef);
                } else {
                    recordPlainKey(button.title(), entries, referenced, violations);
                }

                if (button.text().isBlank()) {
                    violations.add("Blank @ConfigButton text on " + fieldRef);
                } else {
                    recordPlainKey(button.text(), entries, referenced, violations);
                }

                Comment comment = field.getAnnotation(Comment.class);
                if (comment != null) {
                    if (!comment.translation().isBlank()) {
                        violations.add("@ConfigButton ignores Comment.translation() on "
                                + fieldRef + "; put the key in Comment.value()");
                    }

                    if (comment.value().isBlank()) {
                        violations.add("Blank @Comment value on @ConfigButton " + fieldRef);
                    } else {
                        recordKey(comment.value(), entries, referenced, violations);
                    }
                }

                continue;
            }

            if (entry == null) {
                continue;
            }

            if (!field.isAnnotationPresent(ConfigOption.Hidden.class)) {
                if (entry.translation().isBlank()) {
                    violations.add("Missing @ConfigEntry.translation on " + fieldRef);
                } else {
                    recordPlainKey(entry.translation(), entries, referenced, violations);
                }

                Comment comment = field.getAnnotation(Comment.class);
                if (comment != null) {
                    if (comment.translation().isBlank()) {
                        violations.add("Missing @Comment.translation on " + fieldRef);
                    } else {
                        recordKey(comment.translation(), entries, referenced, violations);
                    }
                }
            }

            Class<?> fieldType = field.getType();
            if (fieldType.isArray() && fieldType.getComponentType().isEnum()) {
                if (!field.isAnnotationPresent(ConfigOption.Draggable.class)) {
                    ConfigOption.Select select = field.getAnnotation(ConfigOption.Select.class);
                    if (select == null) {
                        violations.add("Non-draggable Enum[] field must declare @ConfigOption.Select: " + fieldRef);
                    } else {
                        recordPlainKey(select.value(), entries, referenced, violations);
                    }
                }

                checkEnumTypeTranslatable(fieldType.getComponentType(), fieldRef, violations);
            } else if (fieldType.isEnum()) {
                checkEnumTypeTranslatable(fieldType, fieldRef, violations);
            } else if (fieldType.isAnnotationPresent(ConfigObject.class)) {
                scanConfigClass(fieldType, entries, referenced, violations, visited);
            } else if (List.class.isAssignableFrom(fieldType)) {
                Class<?> elementType = resolveListElementType(field);
                if (elementType != null && elementType.isAnnotationPresent(ConfigObject.class)) {
                    scanConfigClass(elementType, entries, referenced, violations, visited);
                }
            }
        }

        Config rootConfig = configClass.getAnnotation(Config.class);
        if (rootConfig != null) {
            for (Class<?> category : rootConfig.categories()) {
                scanConfigClass(category, entries, referenced, violations, visited);
            }
        }

        Category categoryAnnotation = configClass.getAnnotation(Category.class);
        if (categoryAnnotation != null) {
            for (Class<?> subCategory : categoryAnnotation.categories()) {
                scanConfigClass(subCategory, entries, referenced, violations, visited);
            }
        }
    }

    private static void recordKey(
            @NotNull String key,
            @NotNull Map<String, JsonElement> entries,
            @NotNull Set<String> referenced,
            @NotNull List<String> violations
    ) {
        referenced.add(key);
        JsonElement value = entries.get(key);
        if (value == null) {
            violations.add("Missing lang key in assets/bazaarutils/lang/en_us.json5: \"" + key + "\"");
        } else if (value.isJsonPrimitive()) {
            if (!value.getAsJsonPrimitive().isString()) {
                violations.add("Lang key \"" + key + "\" must be a string or rich component, got: " + value);
            } else if (value.getAsString().isBlank()) {
                violations.add("Lang key \"" + key + "\" must not be blank");
            }
        } else if (value.isJsonArray()) {
            if (value.getAsJsonArray().isEmpty()) {
                violations.add("Rich translation array for \"" + key + "\" must not be empty");
            }
        } else if (value.isJsonObject()) {
            if (value.getAsJsonObject().isEmpty()) {
                violations.add("Rich translation object for \"" + key + "\" must not be empty");
            }
        } else {
            violations.add("Unsupported JSON value for lang key \"" + key + "\": " + value);
        }
    }

    private static void recordPlainKey(
            @NotNull String key,
            @NotNull Map<String, JsonElement> entries,
            @NotNull Set<String> referenced,
            @NotNull List<String> violations
    ) {
        referenced.add(key);
        JsonElement value = entries.get(key);
        if (value == null) {
            violations.add("Missing plain lang key in assets/bazaarutils/lang/en_us.json5: \"" + key + "\"");
        } else if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            violations.add("Lang key \"" + key + "\" must be a plain string (not a rich component), got: " + value);
        } else if (value.getAsString().isBlank()) {
            violations.add("Plain lang key \"" + key + "\" must not be blank");
        }
    }

    private static void checkEnumTypeTranslatable(
            @NotNull Class<?> enumType,
            @NotNull String fieldRef,
            @NotNull List<String> violations
    ) {
        if (NON_TRANSLATABLE_ENUM_ALLOWLIST.contains(enumType)) {
            return;
        }

        if (!Translatable.class.isAssignableFrom(enumType)) {
            violations.add("Config-exposed enum " + enumType.getName() + " on " + fieldRef + " must implement Translatable");
        }
    }

    private static Class<?> resolveListElementType(@NotNull Field field) {
        Type generic = field.getGenericType();
        if (generic instanceof ParameterizedType parameterized) {
            Type[] args = parameterized.getActualTypeArguments();
            if (args.length == 1 && args[0] instanceof Class<?> clazz) {
                return clazz;
            }
        }

        return null;
    }
}
