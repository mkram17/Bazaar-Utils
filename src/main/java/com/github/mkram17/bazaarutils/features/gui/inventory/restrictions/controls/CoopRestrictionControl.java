package com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls;

import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.RestrictionTarget;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;

public final class CoopRestrictionControl implements RestrictionControl<CoopRestrictionControl.Rule> {
    public enum Rule {
        COOP_PEER
    }

    private static final RestrictionTarget[] EMPTY_TARGETS = new RestrictionTarget[0];

    private final @NotNull Optional<String> peerUsername;

    public CoopRestrictionControl(@NotNull Optional<String> peerUsername) {
        this.peerUsername = peerUsername;
    }

    public static @NotNull CoopRestrictionControl of(@NotNull OrderAttribution.CoopPeer peer) {
        return new CoopRestrictionControl(peer.username());
    }

    @Override
    public RestrictionTarget[] getTargets() {
        return EMPTY_TARGETS;
    }

    @Override
    public Rule getRule() {
        return Rule.COOP_PEER;
    }

    @Override
    public boolean shouldRestrict(OrderInfo item) {
        return true;
    }

    @Override
    public String describeRule() {
        return peerUsername
                .map(name -> "CO-OP PEER (" + name + ")")
                .orElse("CO-OP PEER");
    }
}
