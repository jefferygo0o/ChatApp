package uk.co.localchat.mobile;

/** Qwen3 offers an on/off switch, not a hard reasoning time or separate token cap. */
final class ThinkingEffort {
    static String normalize(String effort) {
        return "instant".equals(effort)||"quick".equals(effort)||"deep".equals(effort) ? effort : "balanced";
    }
    static boolean enabled(String effort) { return !"instant".equals(normalize(effort)); }
    static String instruction(String effort) {
        switch(normalize(effort)) {
            case "instant": return "Answer directly, with no extended reasoning.";
            case "quick": return "Reason very briefly, only as much as necessary, then answer promptly.";
            case "deep": return "For difficult tasks, consider alternatives, verify assumptions and check your answer carefully. Do not reveal your private reasoning.";
            default: return "Reason proportionately to the task and answer efficiently.";
        }
    }
    static int predictionLimit(String effort, boolean ui) {
        // This is a combined generation ceiling, NOT a thinking-only budget.
        return "deep".equals(normalize(effort)) ? (ui ? 2560 : 2048) : (ui ? 2048 : 1400);
    }
    static int contextLimit(String effort, boolean ui) {
        return ui || "deep".equals(normalize(effort)) ? 4096 : 2048;
    }
}
