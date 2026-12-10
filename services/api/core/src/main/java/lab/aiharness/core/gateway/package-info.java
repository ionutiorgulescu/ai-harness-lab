/**
 * The port to the model gateway: what the agent loop needs from a model, with no HTTP in sight.
 * The app module implements it over the gateway's HTTP API; tests implement it with scripted
 * replies.
 */
@NullMarked
package lab.aiharness.core.gateway;

import org.jspecify.annotations.NullMarked;
