package com.github.mkram17.bazaarutils.utils.debug;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ErrorReportTest {
    @Test
    void distinguishesPreInitNullResolverFromMissingTopicProvider() {
        String preInitReport = ErrorReport.withTopics(DebugDumpTopic.API)
                .field("Phase", "early")
                .render("test.early", "Early failure", null, null);

        assertTrue(preInitReport.contains("Topic Unavailable (pre-init): api"));
        assertTrue(preInitReport.contains("Topic Unavailable (pre-init): general"));

        ErrorReport.TopicResolver emptyResolver = topic -> Optional.empty();
        String missingProviderReport = ErrorReport.withTopics(DebugDumpTopic.API)
                .render("test.missing", "Missing provider", null, emptyResolver);

        assertTrue(missingProviderReport.contains("Unknown Topic: api"));
        assertTrue(missingProviderReport.contains("Unknown Topic: general"));
    }

    @Test
    void embedsResolvedTopicsAndDeduplicatesGeneralTopic() {
        ErrorReport.TopicResolver resolver = topic -> Optional.of(
                DebugBuilder.build("Topic " + topic.key(), dump -> dump.field("Key", topic.key()))
        );

        String rendered = ErrorReport.withTopics(DebugDumpTopic.API, DebugDumpTopic.API, DebugDumpTopic.GENERAL)
                .field("Extra", "context")
                .render("test.resolved", "Something broke", new IllegalStateException("boom"), resolver);

        assertTrue(rendered.startsWith("```yaml\n"));
        assertTrue(rendered.contains("Message: Something broke"));
        assertTrue(rendered.contains("Exception: IllegalStateException: boom"));
        assertTrue(rendered.contains("Extra: context"));
        assertTrue(rendered.contains("Topic api:\n  Key: api"));
        assertTrue(rendered.contains("Topic general:\n  Key: general"));

        int firstGeneral = rendered.indexOf("Topic general:");
        int secondGeneral = rendered.indexOf("Topic general:", firstGeneral + 1);
        assertFalse(secondGeneral >= 0, "GENERAL topic should only be attached once");
    }
}
