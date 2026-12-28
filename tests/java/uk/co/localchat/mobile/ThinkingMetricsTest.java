package uk.co.localchat.mobile;
public class ThinkingMetricsTest {
    private static void eq(double expected,double actual){if(Math.abs(expected-actual)>1e-6)throw new AssertionError(expected+" != "+actual);}
    private static void yes(boolean value){if(!value)throw new AssertionError("false");}
    public static void main(String[] args) {
        long s=1_000_000_000L;
        GenerationMetrics m=new GenerationMetrics(s);
        yes(m.markThinking(3*s));yes(!m.markThinking(4*s));yes(m.markAnswer(8*s));yes(!m.markAnswer(9*s));
        eq(2,m.prepareSeconds(10*s));eq(5,m.thinkingSeconds(10*s));eq(2,m.answerSeconds(10*s));eq(9,m.totalSeconds(10*s));
        yes(m.hasThinking());yes(m.hasAnswer());
        GenerationMetrics instant=new GenerationMetrics(s);yes(instant.markAnswer(2*s));yes(!instant.markThinking(3*s));eq(0,instant.thinkingSeconds(4*s));eq(1,instant.prepareSeconds(4*s));eq(2,instant.answerSeconds(4*s));
        GenerationMetrics interrupted=new GenerationMetrics(s);interrupted.markThinking(2*s);eq(3,interrupted.thinkingSeconds(5*s));eq(0,interrupted.answerSeconds(5*s));
        yes(!ThinkingEffort.enabled("instant"));yes(ThinkingEffort.enabled("quick"));yes(ThinkingEffort.enabled("balanced"));yes(ThinkingEffort.enabled("deep"));
        yes("balanced".equals(ThinkingEffort.normalize("arbitrary")));yes("balanced".equals(ThinkingEffort.normalize(null)));
        yes(ThinkingEffort.predictionLimit("deep",true)>ThinkingEffort.predictionLimit("balanced",true));
        yes(ThinkingEffort.instruction("quick").contains("briefly"));yes(ThinkingEffort.instruction("deep").contains("verify"));
        System.out.println("PASS: Thinking effort controls, duration phases and monotonic-clock calculations");
    }
}
