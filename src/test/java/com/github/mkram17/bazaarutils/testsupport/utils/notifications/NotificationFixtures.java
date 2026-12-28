package com.github.mkram17.bazaarutils.testsupport.utils.notifications;

import com.github.mkram17.bazaarutils.config.features.notification.OrderNotificationRule;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationSubject;
import com.github.mkram17.bazaarutils.features.notification.order.OrderNotificationTopic;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.BazaarChatCommand;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationSubject;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationTopic;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;

/** Fluent builders and domain-named factories for notification test subjects, rules, and position contexts. */
public final class NotificationFixtures {
    private static final ProfileKey DEFAULT_PROFILE = RequestFixtures.profile("TestProfile");

    private NotificationFixtures() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull SubjectBuilder subject(@NotNull NotificationTopic topic) {
        return new SubjectBuilder(topic);
    }

    public static @NotNull OrderSubjectBuilder orderSubject(@NotNull Order order) {
        return new OrderSubjectBuilder(order);
    }

    public static @NotNull OrderRuleBuilder orderRule() {
        return new OrderRuleBuilder();
    }

    public static @NotNull PricingPosition.PositionContext soleTopOfBook(long volume) {
        PriceLevel.Occupancy occ = PriceLevel.Occupancy.of(volume, 1);
        return new PricingPosition.PositionContext(0, occ, occ, occ);
    }

    public static @NotNull PricingPosition.PositionContext sharedTopWithSelf(
            long subjectVolume,
            long totalVolume,
            int totalOrders
    ) {
        PriceLevel.Occupancy total = PriceLevel.Occupancy.of(totalVolume, totalOrders);
        PriceLevel.Occupancy self = PriceLevel.Occupancy.of(subjectVolume, 1);
        return new PricingPosition.PositionContext(0, total, total, self);
    }

    public static @NotNull PricingPosition.PositionContext sharedTopWithExternal(
            long subjectVolume,
            long totalVolume,
            int totalOrders
    ) {
        PriceLevel.Occupancy total = PriceLevel.Occupancy.of(totalVolume, totalOrders);
        PriceLevel.Occupancy self = PriceLevel.Occupancy.of(subjectVolume, 1);
        return new PricingPosition.PositionContext(0, total, self, self);
    }

    public static @NotNull PricingPosition.PositionContext outbidBy(int levelsAhead) {
        return PricingPosition.PositionContext.outbid(levelsAhead);
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public record TestSubject(
            @NotNull NotificationTopic topic,
            @NotNull Object batchKey,
            @NotNull Optional<Object> entityKey,
            @NotNull ProfileKey profileKey,
            boolean currentProfile,
            @NotNull String label,
            int count
    ) implements NotificationSubject {
        @Override
        public @NotNull ProfileKey getProfileKey() {
            return profileKey;
        }

        @Override
        public boolean isCurrentProfile() {
            return currentProfile;
        }

        @Override
        public @NotNull Optional<Object> entityKey() {
            return entityKey;
        }

        @Override
        public @NotNull NotificationSubject coalesceWith(@NotNull NotificationSubject incoming) {
            if (incoming instanceof TestSubject next) {
                return new TestSubject(
                        next.topic,
                        next.batchKey,
                        next.entityKey,
                        next.profileKey,
                        next.currentProfile,
                        next.label,
                        this.count + next.count
                );
            }
            return incoming;
        }

        @Override
        public @NotNull String describe() {
            return label;
        }
    }

    public static final class SubjectBuilder {
        private final @NotNull NotificationTopic topic;

        private @NotNull Object batchKey = "key";
        private @NotNull Optional<Object> entityKey = Optional.empty();
        private @NotNull ProfileKey profileKey = DEFAULT_PROFILE;
        private boolean currentProfile = true;
        private @NotNull String label;
        private int count = 1;

        private SubjectBuilder(@NotNull NotificationTopic topic) {
            this.topic = topic;
            this.label = topic.id();
        }

        public @NotNull SubjectBuilder batchKey(@NotNull Object batchKey) {
            this.batchKey = batchKey;
            return this;
        }

        public @NotNull SubjectBuilder entityKey(@NotNull Object entityKey) {
            this.entityKey = Optional.of(entityKey);
            return this;
        }

        public @NotNull SubjectBuilder profile(@NotNull ProfileKey profileKey) {
            this.profileKey = profileKey;
            return this;
        }

        public @NotNull SubjectBuilder currentProfile(boolean currentProfile) {
            this.currentProfile = currentProfile;
            return this;
        }

        public @NotNull SubjectBuilder label(@NotNull String label) {
            this.label = label;
            return this;
        }

        public @NotNull SubjectBuilder count(int count) {
            this.count = count;
            return this;
        }

        public @NotNull TestSubject build() {
            return new TestSubject(topic, batchKey, entityKey, profileKey, currentProfile, label, count);
        }
    }

    public static final class OrderSubjectBuilder {
        private final @NotNull Order order;

        private @NotNull OrderNotificationTopic topic = OrderNotificationTopic.OUTBID;
        private @NotNull ProfileKey profileKey = DEFAULT_PROFILE;
        private int filledDelta;

        private OrderSubjectBuilder(@NotNull Order order) {
            this.order = order;
        }

        public @NotNull OrderSubjectBuilder topic(@NotNull OrderNotificationTopic topic) {
            this.topic = topic;
            return this;
        }

        public @NotNull OrderSubjectBuilder profile(@NotNull ProfileKey profileKey) {
            this.profileKey = profileKey;
            return this;
        }

        public @NotNull OrderSubjectBuilder filledDelta(int filledDelta) {
            this.filledDelta = filledDelta;
            return this;
        }

        public @NotNull OrderNotificationSubject build() {
            return new OrderNotificationSubject(topic, order, profileKey, filledDelta);
        }
    }

    public static final class OrderRuleBuilder {
        private final OrderNotificationRule rule = new OrderNotificationRule();

        private OrderRuleBuilder() {
            rule.enabled = true;
            rule.topics = new OrderNotificationTopic[]{ OrderNotificationTopic.OUTBID };
            rule.channels = new NotificationBusType[]{ NotificationBusType.CHAT };
        }

        public @NotNull OrderRuleBuilder enabled() {
            rule.enabled = true;
            return this;
        }

        public @NotNull OrderRuleBuilder disabled() {
            rule.enabled = false;
            return this;
        }

        public @NotNull OrderRuleBuilder enabled(boolean enabled) {
            rule.enabled = enabled;
            return this;
        }

        public @NotNull OrderRuleBuilder topics(@NotNull OrderNotificationTopic... topics) {
            rule.topics = topics.clone();
            return this;
        }

        public @NotNull OrderRuleBuilder channels(@NotNull NotificationBusType... channels) {
            rule.channels = channels.clone();
            return this;
        }

        public @NotNull OrderRuleBuilder allChannels() {
            rule.channels = NotificationBusType.values();
            return this;
        }

        public @NotNull OrderRuleBuilder batch(boolean batch) {
            rule.batch = batch;
            return this;
        }

        public @NotNull OrderRuleBuilder selfOutbid(boolean selfOutbid) {
            rule.selfOutbid = selfOutbid;
            return this;
        }

        public @NotNull OrderRuleBuilder clickCommand(@NotNull BazaarChatCommand command) {
            rule.clickCommand = command;
            return this;
        }

        public @NotNull OrderRuleBuilder autoCommand(@NotNull BazaarChatCommand command) {
            rule.autoCommand = command;
            return this;
        }

        public @NotNull OrderRuleBuilder sound(@NotNull String id, float volume, float pitch) {
            rule.soundId = id;
            rule.soundVolume = volume;
            rule.soundPitch = pitch;
            return this;
        }

        public @NotNull OrderRuleBuilder soundId(@NotNull String id) {
            rule.soundId = id;
            return this;
        }

        public @NotNull OrderRuleBuilder soundVolume(float volume) {
            rule.soundVolume = volume;
            return this;
        }

        public @NotNull OrderRuleBuilder soundPitch(float pitch) {
            rule.soundPitch = pitch;
            return this;
        }

        public @NotNull OrderNotificationRule build() {
            return rule;
        }
    }
}
