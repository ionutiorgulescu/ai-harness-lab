package lab.aiharness.app.runs;

import java.time.InstantSource;
import lab.aiharness.app.config.AgentProperties;
import lab.aiharness.core.gateway.ModelGateway;
import lab.aiharness.core.loop.AgentLoop;
import lab.aiharness.core.prompt.SystemPrompt;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Builds core's agent loop from the app's parts: the gateway adapter and the configured limits. */
@Configuration(proxyBeanMethods = false)
public class AgentConfiguration {

    /** The clock runs read "now" from; tests replace it. */
    @Bean
    InstantSource clock() {
        return InstantSource.system();
    }

    @Bean
    AgentLoop agentLoop(ModelGateway gateway, AgentProperties properties, InstantSource clock) {
        return new AgentLoop(gateway, properties.limits(), clock);
    }

    @Bean
    SystemPrompt researchAgentPrompt() {
        return SystemPrompt.researchAgent();
    }
}
