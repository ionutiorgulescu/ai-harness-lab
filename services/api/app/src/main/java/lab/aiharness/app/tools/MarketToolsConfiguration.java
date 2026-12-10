package lab.aiharness.app.tools;

import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.core.tool.Toolbox;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The tools the research agent gets, in the order the model sees them. */
@Configuration(proxyBeanMethods = false)
public class MarketToolsConfiguration {

    @Bean
    Toolbox marketTools(MarketQueries queries) {
        return Toolbox.of(
                new ListTickersTool(queries),
                new GetProfileTool(queries),
                new GetQuoteTool(queries),
                new GetKeyStatsTool(queries),
                new GetPricesTool(queries),
                new GetFinancialsTool(queries),
                new GetNewsTool(queries));
    }
}
