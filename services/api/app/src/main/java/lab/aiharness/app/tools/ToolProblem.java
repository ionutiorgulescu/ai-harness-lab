package lab.aiharness.app.tools;

/** A mistake in the model's call, explained so the model can fix it. Becomes a tool failure. */
final class ToolProblem extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String answer;

    ToolProblem(String answer) {
        super(answer, null, false, false); // no stack trace: it is an answer, not a bug
        this.answer = answer;
    }

    /** What the model reads. */
    String answer() {
        return answer;
    }
}
