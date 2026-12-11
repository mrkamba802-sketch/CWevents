package me.clacyworld.cwairdrop.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Text {

    private static final LegacyComponentSerializer AMPERSAND =
            LegacyComponentSerializer.builder().character('&').hexColors().build();
    private static final LegacyComponentSerializer SECTION =
            LegacyComponentSerializer.builder().character('§').hexColors().build();
    private static final Pattern GRADIENT_TAG = Pattern.compile(
            "<gradient:(#[0-9a-fA-F]{6}):(#[0-9a-fA-F]{6})>(.*?)</gradient>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern CLASSIC_BLUE_GRADIENT = Pattern.compile(
            "<blue-gradient>(.*?)</blue-gradient>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    private Text() {
    }

    public static Component component(String text) {
        String input = text == null ? "" : text;
        Matcher matcher = GRADIENT_TAG.matcher(input);
        Component result = Component.empty();
        int previousEnd = 0;

        while (matcher.find()) {
            result = result.append(AMPERSAND.deserialize(
                    input.substring(previousEnd, matcher.start())));
            result = result.append(gradient(
                    matcher.group(3), matcher.group(1), matcher.group(2)));
            previousEnd = matcher.end();
        }

        return result.append(AMPERSAND.deserialize(input.substring(previousEnd)));
    }

    private static Component gradient(String value, String startHex, String endHex) {
        int[] start = rgb(startHex);
        int[] end = rgb(endHex);
        int[] codePoints = value.codePoints().toArray();
        Component result = Component.empty();

        for (int i = 0; i < codePoints.length; i++) {
            double progress = codePoints.length <= 1
                    ? 0.0 : i / (double) (codePoints.length - 1);
            int red = interpolate(start[0], end[0], progress);
            int green = interpolate(start[1], end[1], progress);
            int blue = interpolate(start[2], end[2], progress);
            Component character = Component.text(new String(Character.toChars(codePoints[i])))
                    .color(TextColor.color(red, green, blue));
            result = result.append(character);
        }

        return result;
    }

    private static int[] rgb(String hex) {
        String value = hex.substring(1);
        return new int[] {
                Integer.parseInt(value.substring(0, 2), 16),
                Integer.parseInt(value.substring(2, 4), 16),
                Integer.parseInt(value.substring(4, 6), 16)
        };
    }

    private static int interpolate(int from, int to, double progress) {
        return (int) Math.round(from + (to - from) * progress);
    }

    /**
     * Renders the configurable two-tone blue gradient using only classic Minecraft
     * color codes (&3 and &b), so legacy BossBar titles never contain hex sequences.
     */
    public static String legacy(String text) {
        String input = text == null ? "" : text;
        if (CLASSIC_BLUE_GRADIENT.matcher(input).find()) {
            // Для BossBar отдаём только стандартные §-коды без hex/§x.
            return expandClassicBlueGradient(input).replace('&', '§');
        }
        return SECTION.serialize(component(input));
    }

    private static String expandClassicBlueGradient(String input) {
        Matcher matcher = CLASSIC_BLUE_GRADIENT.matcher(input);
        StringBuilder output = new StringBuilder(input.length() + 32);
        int previousEnd = 0;
        while (matcher.find()) {
            output.append(input, previousEnd, matcher.start());
            int[] codePoints = matcher.group(1).codePoints().toArray();
            for (int i = 0; i < codePoints.length; i++) {
                double progress = codePoints.length <= 1
                        ? 0.0 : i / (double) (codePoints.length - 1);
                output.append(progress < 0.5 ? "&3" : "&b");
                output.appendCodePoint(codePoints[i]);
            }
            previousEnd = matcher.end();
        }
        output.append(input, previousEnd, input.length());
        return output.toString();
    }
}
