package me.clacyworld.cwairdrop.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

public final class Text {

    private static final LegacyComponentSerializer AMPERSAND =
            LegacyComponentSerializer.legacyAmpersand();
    private static final LegacyComponentSerializer SECTION =
            LegacyComponentSerializer.legacySection();

    private Text() {
    }

    public static Component component(String text) {
        return AMPERSAND.deserialize(text == null ? "" : text);
    }

    public static String legacy(String text) {
        return SECTION.serialize(component(text));
    }
}
