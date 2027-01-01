package dev.hbrauveres.xove.user;

import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a name and an About may hold: letters of any language, numbers, spaces, punctuation and
 * emoji; trimmed, runs of spaces made one; never markup, invisible or direction-changing
 * characters. Lengths count characters as people see them, an emoji as one.
 */
public final class NameRules {

    public static final int NAME_MIN = 2;
    public static final int NAME_MAX = 32;
    public static final int ABOUT_MAX = 160;
    public static final int COMMENT_MAX = 500;
    public static final int DESCRIPTION_MAX = 80;
    public static final int HANDLE_MAX = 64;
    public static final int LINK_MAX = 512;
    static final String FALLBACK_NAME = "Member";
    /** The code points a character may take at most (an emoji such as 👩‍💻 is 3): what the database holds. */
    static final int CODE_POINTS_PER_CHARACTER = 4;

    public static final int REASON_MAX = 200;
    public static final int MESSAGE_MAX = 500;
    public static final int MESSAGE_LINES = 10;

    /** Joins emoji into one (👩‍💻) and picks their look: kept inside an emoji. */
    private static final int ZERO_WIDTH_JOINER = 0x200D;
    /** Characters that show nothing although they aren't spaces. */
    private static final Set<Integer> BLANKS = Set.of(0x115F, 0x1160, 0x3164, 0xFFA0, 0x2800, 0x180E);
    private static final Pattern SPACES = Pattern.compile("[\\p{Zs}\\t]+");
    private static final Pattern LINES = Pattern.compile(" *\\R *");
    private static final Pattern EMPTY_LINES = Pattern.compile("\n{3,}");
    private static final Pattern GRAPHEME = Pattern.compile("\\X");

    private NameRules() {
    }

    /** A name as it's kept, or why it's refused. */
    public static String name(String typed) {
        String name = SPACES.matcher(typed == null ? "" : typed).replaceAll(" ").strip();
        checkCharacters(name, false, "A name");
        if (length(name) < NAME_MIN || longer(name, NAME_MAX)) {
            throw new RuleBroken("A name needs " + NAME_MIN + " to " + NAME_MAX + " characters.");
        }
        return name;
    }

    /** An About as it's kept (null when empty), or why it's refused. */
    public static String about(String typed) {
        if (typed == null) {
            return null;
        }
        String about = LINES.matcher(SPACES.matcher(typed).replaceAll(" ")).replaceAll("\n").strip();
        if (about.isEmpty()) {
            return null;
        }
        checkCharacters(about, true, "About");
        if (longer(about, ABOUT_MAX)) {
            throw new RuleBroken("About holds up to " + ABOUT_MAX + " characters.");
        }
        return about;
    }

    /** What a room is for, in one line, as it's kept (null when empty); or why it's refused. */
    public static String description(String typed) {
        String description = SPACES.matcher(typed == null ? "" : typed).replaceAll(" ").strip();
        if (description.isEmpty()) {
            return null;
        }
        if (LINES.matcher(description).find()) {
            throw new RuleBroken("A description is one line.");
        }
        checkCharacters(description, false, "A description");
        if (longer(description, DESCRIPTION_MAX)) {
            throw new RuleBroken("A description holds up to " + DESCRIPTION_MAX + " characters.");
        }
        return description;
    }

    /** A comment as it's kept: About's rules, 1 to 500 characters; or why it's refused. */
    public static String comment(String typed) {
        String text = LINES.matcher(SPACES.matcher(typed == null ? "" : typed).replaceAll(" ")).replaceAll("\n").strip();
        if (text.isEmpty()) {
            throw new RuleBroken("A comment needs some text.");
        }
        checkCharacters(text, true, "A comment");
        if (longer(text, COMMENT_MAX)) {
            throw new RuleBroken("A comment holds up to " + COMMENT_MAX + " characters.");
        }
        return text;
    }

    /**
     * A chat message as it's passed on: 1 to 500 characters in up to 10 lines; or why it's refused. What can't
     * be seen is taken out rather than refused, and {@code <} and {@code >} are only text.
     */
    public static String message(String typed) {
        var seen = new StringBuilder();
        (typed == null ? "" : typed).codePoints().filter(c -> breaks(c) || !unseen(c))
                .forEach(seen::appendCodePoint);
        String text = LINES.matcher(SPACES.matcher(seen).replaceAll(" ")).replaceAll("\n");
        text = EMPTY_LINES.matcher(text).replaceAll("\n\n").strip();
        if (text.codePoints().allMatch(c -> c == ZERO_WIDTH_JOINER || Character.isWhitespace(c))) {
            throw new RuleBroken("A message needs some text.");
        }
        if (longer(text, MESSAGE_MAX)) {
            throw new RuleBroken("A message holds up to " + MESSAGE_MAX + " characters.");
        }
        if (text.lines().count() > MESSAGE_LINES) {
            throw new RuleBroken("A message holds up to " + MESSAGE_LINES + " lines.");
        }
        return text;
    }

    /**
     * Why someone was timed out or banned, in one line, as it's kept (null when empty); or why it's refused. As
     * in a message, what can't be seen is taken out, and {@code <} and {@code >} are only text.
     */
    public static String reason(String typed) {
        var seen = new StringBuilder();
        (typed == null ? "" : typed).codePoints().filter(c -> breaks(c) || !unseen(c))
                .forEach(seen::appendCodePoint);
        String reason = SPACES.matcher(LINES.matcher(seen).replaceAll(" ")).replaceAll(" ").strip();
        if (reason.codePoints().allMatch(c -> c == ZERO_WIDTH_JOINER || Character.isWhitespace(c))) {
            return null;
        }
        if (longer(reason, REASON_MAX)) {
            throw new RuleBroken("A reason holds up to " + REASON_MAX + " characters.");
        }
        return reason;
    }

    /** A name on another network (1 to 64 characters, the name's rules), or why it's refused. */
    public static String handle(String typed) {
        String handle = SPACES.matcher(typed == null ? "" : typed).replaceAll(" ").strip();
        checkCharacters(handle, false, "An account's name");
        if (handle.isEmpty() || longer(handle, HANDLE_MAX)) {
            throw new RuleBroken("An account's name needs 1 to " + HANDLE_MAX + " characters.");
        }
        return handle;
    }

    /** A link to an account: {@code https} only, up to 512 characters; null when empty. */
    public static String link(String typed) {
        if (typed == null || typed.isBlank()) {
            return null;
        }
        String link = typed.strip();
        try {
            var uri = new java.net.URI(link);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null || link.length() > LINK_MAX
                    || link.chars().anyMatch(c -> c <= ' ' || c == '<' || c == '>' || c == '"')) {
                throw new RuleBroken("A link must start with https:// and hold up to " + LINK_MAX + " characters.");
            }
            return link;
        } catch (java.net.URISyntaxException e) {
            throw new RuleBroken("A link must start with https:// and hold up to " + LINK_MAX + " characters.");
        }
    }

    /** The name a new account starts with: Google's, if it follows the rules, else "Member". */
    public static String firstName(String fromGoogle) {
        try {
            return name(fromGoogle);
        } catch (RuleBroken e) {
            return Optional.ofNullable(fromGoogle).map(String::strip)
                    .filter(n -> n.length() > NAME_MAX)
                    .map(n -> safeCut(n))
                    .orElse(FALLBACK_NAME);
        }
    }

    private static String safeCut(String name) {
        try {
            return name(start(name, NAME_MAX));
        } catch (RuleBroken e) {
            return FALLBACK_NAME;
        }
    }

    /** The first characters of a text, as people see them: never half an emoji. */
    public static String start(String text, int characters) {
        var graphemes = GRAPHEME.matcher(text);
        int end = 0;
        for (int i = 0; i < characters && graphemes.find(); i++) {
            end = graphemes.end();
        }
        return text.substring(0, end);
    }

    public static int length(String text) {
        return (int) GRAPHEME.matcher(text).results().count();
    }

    /** Past its limit in characters, or in the code points its column holds. */
    private static boolean longer(String text, int max) {
        return length(text) > max || text.codePointCount(0, text.length()) > max * CODE_POINTS_PER_CHARACTER;
    }

    private static void checkCharacters(String text, boolean lines, String what) {
        text.codePoints().forEach(c -> {
            if (c == '<' || c == '>') {
                throw new RuleBroken(what + " can't have < or >.");
            }
            if (c == '\n' && lines) {
                return;
            }
            if (unseen(c) || Character.getType(c) == Character.UNASSIGNED) {
                throw new RuleBroken(what + " can't have invisible or direction-changing characters.");
            }
        });
    }

    /** A tab, or what {@code \R} reads as the end of a line. */
    private static boolean breaks(int c) {
        return (c >= '\t' && c <= '\r') || c == 0x85 || c == 0x2028 || c == 0x2029;
    }

    /** Shows nothing, or turns what's around it: never the joiner inside an emoji. */
    private static boolean unseen(int c) {
        if (c == ZERO_WIDTH_JOINER) {
            return false;
        }
        int type = Character.getType(c);
        return type == Character.CONTROL || type == Character.FORMAT
                || type == Character.PRIVATE_USE || type == Character.SURROGATE
                || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                || BLANKS.contains(c);
    }

    /** A rule the text breaks; its message says which, in words for the person. */
    public static final class RuleBroken extends RuntimeException {
        public RuleBroken(String message) {
            super(message);
        }
    }
}
