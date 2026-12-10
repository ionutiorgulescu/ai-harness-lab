/**
 * The agent's read-only market tools: core's {@code Tool} contract over the market-data tables.
 * Each tool answers with compact JSON, and turns a model's mistake (unknown ticker, bad date)
 * into a failure the model can read and correct.
 */
@NullMarked
package lab.aiharness.app.tools;

import org.jspecify.annotations.NullMarked;
