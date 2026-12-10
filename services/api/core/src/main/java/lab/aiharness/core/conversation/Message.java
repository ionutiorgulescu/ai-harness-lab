package lab.aiharness.core.conversation;

/**
 * One turn of the conversation sent to the model. Sealed, like a TypeScript discriminated union
 * on {@code role}: the four records below are the only kinds, and a {@code switch} must handle
 * each.
 */
public sealed interface Message permits SystemMessage, UserMessage, AssistantMessage, ToolMessage {

    String content();
}
