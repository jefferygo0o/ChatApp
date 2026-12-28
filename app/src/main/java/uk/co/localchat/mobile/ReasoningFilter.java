package uk.co.localchat.mobile;

/** Suppresses legacy <think>...</think> even if markers cross streaming chunks. */
final class ReasoningFilter {
    private final StringBuilder pending = new StringBuilder();
    private boolean thinking;
    boolean isThinking() { return thinking; }
    String accept(String token) {
        if (token == null || token.isEmpty()) return "";
        pending.append(token);
        StringBuilder visible = new StringBuilder();
        while (pending.length() > 0) {
            String delimiter = thinking ? "</think>" : "<think>";
            int index = pending.indexOf(delimiter);
            if (index >= 0) {
                if (!thinking) visible.append(pending.substring(0, index));
                pending.delete(0, index + delimiter.length());
                thinking = !thinking;
                continue;
            }
            int keep = 0;
            for (int n = Math.min(delimiter.length() - 1, pending.length()); n > 0; n--) {
                if (pending.substring(pending.length() - n).equals(delimiter.substring(0, n))) {
                    keep = n;
                    break;
                }
            }
            int emit = pending.length() - keep;
            if (!thinking) visible.append(pending.substring(0, emit));
            pending.delete(0, emit);
            break;
        }
        return visible.toString();
    }
    String finish() {
        // A partial marker or unterminated thinking block is never exposed.
        String tail = thinking || pending.toString().startsWith("<") ? "" : pending.toString();
        pending.setLength(0);
        return tail;
    }
}
