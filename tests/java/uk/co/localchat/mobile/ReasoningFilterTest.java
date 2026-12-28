package uk.co.localchat.mobile;
public final class ReasoningFilterTest {
    public static void main(String[] args) {
        verify(new String[]{"<th","ink>private"," reason","</th","ink>Final answer"}, "Final answer");
        verify(new String[]{"<think>private</think>Answer <think>hidden</think> end"}, "Answer  end");
        verify(new String[]{"Visible <think>unfinished private thoughts"}, "Visible ");
        verify(new String[]{"Plain ", "text"}, "Plain text");
        verify(new String[]{"<thi"}, "");
        verify(new String[]{"x < 3 and y > 1"}, "x < 3 and y > 1");
        System.out.println("PASS: streaming reasoning tags are never exposed");
    }
    private static void verify(String[] chunks, String expected) {
        ReasoningFilter f=new ReasoningFilter();
        StringBuilder result=new StringBuilder();
        for(String chunk:chunks) result.append(f.accept(chunk));
        result.append(f.finish());
        if (!expected.equals(result.toString())) throw new AssertionError("Unexpected visible content: "+result);
    }
}
