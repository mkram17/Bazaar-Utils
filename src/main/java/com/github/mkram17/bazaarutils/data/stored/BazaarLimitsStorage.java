package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.features.gui.overlays.BazaarLimitsVisualizer;
import com.github.mkram17.bazaarutils.features.gui.overlays.BazaarLimitsVisualizerCodec;
import com.github.mkram17.bazaarutils.utils.codecs.CodecUtils;
import com.github.mkram17.bazaarutils.utils.storage.profile.ProfileStorage;

import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.List;

@NullMarked
public final class BazaarLimitsStorage {
    public static final ProfileStorage<List<BazaarLimitsVisualizer.OrderLimitEntry>> INSTANCE = new ProfileStorage<>(
            0,
            ArrayList::new,
            "bazaar_limits",
            ignoredVersion -> CodecUtils.mutableList(BazaarLimitsVisualizerCodec.OrderLimitEntry.CODEC)
    );

    private BazaarLimitsStorage() {}
}
