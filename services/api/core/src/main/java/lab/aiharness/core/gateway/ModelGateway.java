package lab.aiharness.core.gateway;

/**
 * Asks a model for its next reply. Like a NestJS provider token with an abstract class: the loop
 * depends on this interface, and the app module binds the real implementation.
 *
 * <p>Blocking by design: the loop runs on a virtual thread, so waiting costs no platform thread.
 */
@FunctionalInterface
public interface ModelGateway {

    /**
     * Sends the conversation and returns the model's next reply.
     *
     * @throws ModelGatewayException when no reply could be produced; its kind says why
     */
    ModelReply chat(ModelRequest request);
}
