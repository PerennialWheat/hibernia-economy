package io.paradaux.treasury.commands;

import io.paradaux.treasury.internal.model.wrapped.WrappedRecap.Screen;
import io.paradaux.treasury.internal.model.wrapped.WrappedRecap.Segment;
import io.paradaux.treasury.internal.model.wrapped.WrappedRecap.Style;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

/** Lay out literal runs for vanilla's 114 pixel book column. Oversized editions use chat. */
public final class WrappedBook {
    private WrappedBook() {}
    private static final int ROWS = 13;
    private final List<Component> pages = new ArrayList<>();
    private int runs;

    public static List<Component> pages(List<Screen> screens) {
        var book = new WrappedBook();
        for (var screen : screens) {
            var rows = new ArrayList<Component>();
            book.wrap(rows, List.of(new Segment(screen.title(), Style.STRONG)));
            rows.add(Component.empty());
            for (var line : screen.lines()) book.wrap(rows, line);
            if (book.runs > 800) return List.of();
            for (int start = 0; start < rows.size(); start += ROWS) {
                if (book.pages.size() >= 100) return List.of();
                var page = Component.empty();
                for (int i = start; i < Math.min(start + ROWS, rows.size()); i++) {
                    if (i > start) page.append("\n");
                    page.append(rows.get(i));
                }
                book.pages.add(page);
            }
        }
        return List.copyOf(book.pages);
    }

    private void wrap(List<Component> rows, List<Segment> segments) {
        var row = Component.empty();
        int width = 0;
        for (var segment : segments) {
            var text = segment.text();
            int start = 0;
            while (start < text.length()) {
                int end = start;
                int space = -1;
                while (end < text.length()) {
                    int cp = text.codePointAt(end);
                    // Conservative advances for the default font, including bold and wide glyphs.
                    int advance = (cp == ' ' ? 4 : cp < 127 ? 7 : 10) + (segment.style() == Style.STRONG ? 1 : 0);
                    if (cp == '\n' || width + advance > 112) break;
                    width += advance;
                    end += Character.charCount(cp);
                    if (cp == ' ') space = end;
                }
                boolean newline = end < text.length() && text.charAt(end) == '\n';
                if (!newline && end < text.length() && space > start) end = space;
                if (end > start) {
                    row.append(Component.literal(text.substring(start, end)).withStyle(s -> switch (segment.style()) {
                        case MONEY -> s.withColor(ChatFormatting.DARK_GREEN);
                        case HIGHLIGHT -> s.withColor(ChatFormatting.DARK_AQUA);
                        case STRONG -> s.withColor(ChatFormatting.DARK_BLUE).withBold(true);
                        case MUTED -> s.withColor(ChatFormatting.DARK_GRAY);
                        default -> s;
                    }));
                    runs++;
                }
                if (end < text.length()) {
                    rows.add(row);
                    row = Component.empty();
                    width = 0;
                }
                start = newline ? end + 1 : end;
            }
        }
        rows.add(row);
    }
}
