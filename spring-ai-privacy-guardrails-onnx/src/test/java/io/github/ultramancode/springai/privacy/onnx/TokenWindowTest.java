package io.github.ultramancode.springai.privacy.onnx;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TokenWindowTest {

    @Test
    void aTextThatFitsNeedsOneWindow() {
        assertThat(TokenWindow.plan(1, 6, 2)).containsExactly(new TokenWindow(0, 1));
        assertThat(TokenWindow.plan(6, 6, 2)).containsExactly(new TokenWindow(0, 6));
    }

    @Test
    void eachWindowStartsWithTheLastTokensOfTheWindowBeforeIt() {
        assertThat(TokenWindow.plan(10, 6, 4)).containsExactly(
                new TokenWindow(0, 6),
                new TokenWindow(2, 8),
                new TokenWindow(4, 10));
        assertThat(TokenWindow.plan(7, 6, 2)).containsExactly(
                new TokenWindow(0, 6),
                new TokenWindow(4, 7));
    }

    @Test
    void windowsWithoutOverlapFollowEachOther() {
        assertThat(TokenWindow.plan(7, 3, 0)).containsExactly(
                new TokenWindow(0, 3),
                new TokenWindow(3, 6),
                new TokenWindow(6, 7));
    }

    @Test
    void windowsCoverEveryTokenAndShareExactlyTheOverlap() {
        for (int windowTokenCount = 1; windowTokenCount <= 12; windowTokenCount++) {
            for (int overlapSize = 0; overlapSize < windowTokenCount; overlapSize++) {
                for (int tokenCount = 1; tokenCount <= 60; tokenCount++) {
                    List<TokenWindow> windows = TokenWindow.plan(tokenCount, windowTokenCount, overlapSize);
                    String description = "tokens %d window %d overlap %d".formatted(
                            tokenCount, windowTokenCount, overlapSize);
                    assertThat(windows.get(0).start()).as(description).isZero();
                    assertThat(windows.get(windows.size() - 1).end()).as(description).isEqualTo(tokenCount);
                    for (int index = 0; index < windows.size(); index++) {
                        TokenWindow window = windows.get(index);
                        assertThat(window.end() - window.start()).as(description).isBetween(1, windowTokenCount);
                        if (index > 0) {
                            TokenWindow previous = windows.get(index - 1);
                            assertThat(previous.end() - previous.start()).as(description)
                                    .isEqualTo(windowTokenCount);
                            assertThat(previous.end() - window.start()).as(description).isEqualTo(overlapSize);
                            // A later window always adds at least one token.
                            assertThat(window.end()).as(description).isGreaterThan(previous.end());
                        }
                    }
                }
            }
        }
    }
}
