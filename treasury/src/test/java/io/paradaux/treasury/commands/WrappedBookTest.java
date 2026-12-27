package io.paradaux.treasury.commands;

import static org.junit.jupiter.api.Assertions.*;

import io.paradaux.treasury.internal.model.wrapped.WrappedRecap.*;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class WrappedBookTest {
    @Test
    void keepsLiteralContentAcrossPages() {
        var value = "<click>123456789".repeat(17);
        var screen = new Screen("Title", List.of(List.of(new Segment(value, Style.STRONG))));
        var pages = WrappedBook.pages(List.of(screen, screen));
        assertTrue(pages.size() >= 4);
        assertEquals(("Title" + value).repeat(2),
                String.join("", pages.stream().map(p -> p.getString()).toList()).replace("\n", ""));
    }

    @Test
    void largeEditionsFallBackToChat() {
        var line = List.of(new Segment("W".repeat(300), Style.PLAIN));
        var screen = new Screen("Title", Collections.nCopies(14, line));
        assertTrue(WrappedBook.pages(Collections.nCopies(12, screen)).isEmpty());
    }
}
