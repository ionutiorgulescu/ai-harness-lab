/**
 * The agent's tools, on core's {@code Tool} contract: the read-only market tools over the
 * market-data tables, and {@code run_python} over the sandbox. Each tool answers with compact
 * JSON, and turns a model's mistake (unknown ticker, bad date, a Python error) into a failure the
 * model can read and correct.
 */
@NullMarked
package lab.aiharness.app.tools;

import org.jspecify.annotations.NullMarked;
