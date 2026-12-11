package lab.aiharness.core.loop;

import static org.assertj.core.api.Assertions.assertThat;

import lab.aiharness.core.tool.Tool;

/**
 * Every {@link AgentLoopTest} scenario again, as if the service restarted after every piece: a
 * new {@link AgentLoop} for each one, and the state saved to JSON and read back in between. The
 * results must be the same as running in one go.
 */
class ResumedAgentLoopTest extends AgentLoopTest {

    @Override
    RunResult run(LoopLimits limits, Tool... tools) {
        RunRequest request = request(tools);
        var saved = RunStateCodec.encode(new AgentLoop(gateway, limits, clock, policy).start(request));
        while (true) {
            RunState state = RunStateCodec.decode(saved);
            assertThat(RunStateCodec.encode(state)).isEqualTo(saved); // nothing lost on the way
            if (state.finished()) {
                return state.result();
            }
            saved = RunStateCodec.encode(new AgentLoop(gateway, limits, clock, policy).advance(request, state));
        }
    }
}
