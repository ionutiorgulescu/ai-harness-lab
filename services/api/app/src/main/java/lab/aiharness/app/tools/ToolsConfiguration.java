package lab.aiharness.app.tools;

import lab.aiharness.app.config.SandboxProperties;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.app.paper.PaperAccount;
import lab.aiharness.app.sandbox.PythonSandbox;
import lab.aiharness.core.tool.Toolbox;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The tools the research agent gets, in the order the model sees them: market data, Python, then
 * the paper account.
 */
@Configuration(proxyBeanMethods = false)
public class ToolsConfiguration {

    @Bean
    Toolbox agentTools(
            MarketQueries queries, PythonSandbox sandbox, SandboxProperties sandboxProperties, PaperAccount account) {
        return Toolbox.of(
                new ListTickersTool(queries),
                new GetProfileTool(queries),
                new GetQuoteTool(queries),
                new GetKeyStatsTool(queries),
                new GetPricesTool(queries),
                new GetRiskStatsTool(queries),
                new GetFinancialsTool(queries),
                new GetNewsTool(queries),
                new RunPythonTool(sandbox, sandboxProperties),
                new GetPortfolioTool(account),
                new AddToWatchlistTool(account),
                new PlacePaperOrderTool(account));
    }
}
