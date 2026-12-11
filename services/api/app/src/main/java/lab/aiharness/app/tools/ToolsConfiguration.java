package lab.aiharness.app.tools;

import java.time.InstantSource;
import lab.aiharness.app.config.SandboxProperties;
import lab.aiharness.app.marketdata.LiveMarketData;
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
            MarketQueries queries,
            LiveMarketData live,
            InstantSource clock,
            PythonSandbox sandbox,
            SandboxProperties sandboxProperties,
            PaperAccount account) {
        return Toolbox.of(
                new ListTickersTool(queries, live),
                new GetProfileTool(queries, live),
                new GetQuoteTool(queries, live),
                new GetKeyStatsTool(queries, live),
                new GetPricesTool(queries, live, clock),
                new GetRiskStatsTool(queries, live, clock),
                new GetFinancialsTool(queries, live),
                new GetNewsTool(queries, live),
                new RunPythonTool(sandbox, sandboxProperties),
                new GetPortfolioTool(account),
                new AddToWatchlistTool(account),
                new PlacePaperOrderTool(account));
    }
}
