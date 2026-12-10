package lab.aiharness.core.loop;

/** Why a run ended without an answer. */
public enum StopReason {
    /** The model kept calling tools until the step limit. */
    MAX_STEPS,
    /** The run used up its token budget. */
    TOKEN_BUDGET,
    /** The run took longer than its time limit. */
    TIMEOUT,
    /** The model called the same tool with the same arguments too often: it is going in circles. */
    REPEATED_CALL,
    /** The reply was cut off at the token limit before it finished. */
    TRUNCATED,
    /** The model finished without an answer or a tool call. */
    NO_ANSWER,
    /** The model gateway could not produce a reply. */
    MODEL_FAILED
}
