/**
 * JSON values as plain immutable data: the shape of tool arguments, JSON Schemas and tool results.
 *
 * <p>Core uses no JSON library (ADR 0012). It builds and writes these values; parsing JSON text
 * happens at the edges, in the app module.
 */
@NullMarked
package lab.aiharness.core.json;

import org.jspecify.annotations.NullMarked;
