package lab.aiharness.app.runs;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lab.aiharness.app.marketdata.Headlines;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.app.runs.RunStore.StoredRun;
import lab.aiharness.core.loop.Step;
import lab.aiharness.core.loop.ToolExecution;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The outside sources a run read, for the report's Sources list: today, the news articles its
 * {@code get_news} calls returned. The model only ever saw each article's id; the title, publisher
 * and link come from the database here, so a link in the console can't have been written or
 * changed by the model or by a headline. Only {@code https} links are given.
 */
@Component
class RunSources {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MarketQueries market;

    RunSources(MarketQueries market) {
        this.market = market;
    }

    /** An article the run read, with the call that read it. */
    record Article(
            String callId,
            String symbol,
            String title,
            String publisher,
            Instant publishedAt,
            String url,
            String domain) {}

    record Response(List<Article> articles) {}

    Response of(StoredRun run) {
        return new Response(RunEvents.stepsOf(run.state()).stream()
                .map(Step::toolExecutions)
                .flatMap(List::stream)
                .filter(call -> call.toolName().equals("get_news") && call.status() == ToolExecution.Status.SUCCEEDED)
                .flatMap(this::articles)
                .toList());
    }

    /** The articles one call returned, in its order, looked up by symbol and id. */
    private Stream<Article> articles(ToolExecution call) {
        JsonNode result = JSON.readTree(call.observation());
        String symbol = result.path("symbol").asString("");
        return result.path("articles")
                .valueStream()
                .map(article -> article.path("id").asString(""))
                .filter(Headlines::plainId)
                .map(id -> market.article(symbol, id))
                .flatMap(Optional::stream)
                .flatMap(article -> link(article.link())
                        .map(url -> new Article(
                                call.callId(),
                                symbol,
                                String.valueOf(Headlines.clean(article.title())),
                                String.valueOf(Headlines.clean(article.publisher())),
                                article.publishedAt().toInstant(),
                                url.toString(),
                                url.getHost()))
                        .stream());
    }

    /** The link if it is a well-formed {@code https} URL with a host. */
    private static Optional<URI> link(String text) {
        try {
            URI url = new URI(text);
            return "https".equals(url.getScheme()) && url.getHost() != null ? Optional.of(url) : Optional.empty();
        } catch (java.net.URISyntaxException e) {
            return Optional.empty();
        }
    }
}
