package dev.memforge.store;

import java.util.ArrayList;
import java.util.List;

/**
 * A Redis-style glob pattern over bytes, used by {@code KEYS}.
 *
 * <p>Supported syntax: {@code *} (any run of bytes, including none), {@code ?} (any one byte),
 * {@code [abc]}, {@code [a-z]}, {@code [^abc]} (a class, optionally negated), and {@code \x}
 * (the literal byte x). A {@code [} without a closing {@code ]} runs to the end of the pattern.
 *
 * <p>Matching takes time proportional to pattern length times text length at worst. It does not
 * backtrack exponentially, because every token other than {@code *} consumes exactly one byte.
 */
public final class GlobPattern {

    private interface Token {
        boolean matches(int unsignedByte);
    }

    /** Marker for {@code *}. Compared by identity, never asked to match. */
    private static final Token STAR = b -> {
        throw new IllegalStateException("STAR is handled by the matcher");
    };

    private final List<Token> tokens;

    private GlobPattern(List<Token> tokens) {
        this.tokens = tokens;
    }

    public static GlobPattern compile(byte[] pattern) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < pattern.length) {
            int c = pattern[i] & 0xFF;
            switch (c) {
                case '*' -> {
                    if (tokens.isEmpty() || tokens.get(tokens.size() - 1) != STAR) {
                        tokens.add(STAR); // consecutive stars are equivalent to one
                    }
                    i++;
                }
                case '?' -> {
                    tokens.add(b -> true);
                    i++;
                }
                case '\\' -> {
                    int literal = i + 1 < pattern.length ? pattern[i + 1] & 0xFF : '\\';
                    tokens.add(b -> b == literal);
                    i += i + 1 < pattern.length ? 2 : 1;
                }
                case '[' -> i = parseClass(pattern, i, tokens);
                default -> {
                    int literal = c;
                    tokens.add(b -> b == literal);
                    i++;
                }
            }
        }
        return new GlobPattern(tokens);
    }

    /** Parses a {@code [...]} class starting at {@code start}. Returns the index after it. */
    private static int parseClass(byte[] pattern, int start, List<Token> tokens) {
        int n = pattern.length;
        int i = start + 1;
        boolean negated = false;
        if (i < n && pattern[i] == '^') {
            negated = true;
            i++;
        }
        List<int[]> ranges = new ArrayList<>();
        while (i < n && pattern[i] != ']') {
            int low;
            if (pattern[i] == '\\' && i + 1 < n) {
                low = pattern[i + 1] & 0xFF;
                i += 2;
            } else {
                low = pattern[i] & 0xFF;
                i++;
            }
            int high = low;
            if (i + 1 < n && pattern[i] == '-' && pattern[i + 1] != ']') {
                if (pattern[i + 1] == '\\' && i + 2 < n) {
                    high = pattern[i + 2] & 0xFF;
                    i += 3;
                } else {
                    high = pattern[i + 1] & 0xFF;
                    i += 2;
                }
            }
            ranges.add(new int[] {Math.min(low, high), Math.max(low, high)});
        }
        if (i < n) {
            i++; // skip the closing ]
        }
        boolean isNegated = negated;
        tokens.add(b -> {
            boolean inside = false;
            for (int[] range : ranges) {
                if (b >= range[0] && b <= range[1]) {
                    inside = true;
                    break;
                }
            }
            return inside != isNegated;
        });
        return i;
    }

    public boolean matches(byte[] text) {
        int t = 0;
        int p = 0;
        int starToken = -1; // index of the most recent * in the pattern
        int starText = 0; // where in the text that * currently stops consuming
        while (t < text.length) {
            if (p < tokens.size() && tokens.get(p) == STAR) {
                starToken = p++;
                starText = t;
            } else if (p < tokens.size() && tokens.get(p).matches(text[t] & 0xFF)) {
                p++;
                t++;
            } else if (starToken >= 0) {
                // Let the last * swallow one more byte and retry from just after it.
                p = starToken + 1;
                t = ++starText;
            } else {
                return false;
            }
        }
        while (p < tokens.size() && tokens.get(p) == STAR) {
            p++;
        }
        return p == tokens.size();
    }
}
