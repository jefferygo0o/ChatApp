package uk.co.localchat.mobile;

/** Tracks timing only, using monotonic timestamps. Never accepts or stores reasoning text. */
final class GenerationMetrics {
    private final long start;
    private long thinking = -1, answer = -1;
    GenerationMetrics(long start) { this.start = start; }
    boolean markThinking(long time) {
        if (thinking >= 0 || answer >= 0) return false;
        thinking = Math.max(start,time);
        return true;
    }
    boolean markAnswer(long time) {
        if (answer >= 0) return false;
        answer = Math.max(thinking >= 0 ? thinking : start,time);
        return true;
    }
    boolean hasThinking() { return thinking >= 0; }
    boolean hasAnswer() { return answer >= 0; }
    double prepareSeconds(long end) { return sec((thinking >= 0 ? thinking : answer >= 0 ? answer : end)-start); }
    double thinkingSeconds(long end) { return thinking < 0 ? 0 : sec((answer >= 0 ? answer : end)-thinking); }
    double answerSeconds(long end) { return answer < 0 ? 0 : sec(end-answer); }
    double totalSeconds(long end) { return sec(end-start); }
    private static double sec(long nano) { return Math.max(0,nano)/1e9; }
}
