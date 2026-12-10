/**
 * Runs: {@code POST /runs} queues a question for the research agent; background workers do it one
 * piece at a time, saving after each, and {@code GET /runs/{id}} shows the answer and its trace.
 */
@NullMarked
package lab.aiharness.app.runs;

import org.jspecify.annotations.NullMarked;
