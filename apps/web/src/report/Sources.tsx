import { useQuery } from '@tanstack/react-query';
import { getRunSources } from '../api/client';
import type { Source } from './evidence';
import styles from './Report.module.css';

/**
 * Where the answer's facts come from: one line per data call. News lines list the articles the
 * run read, with links from the database (`GET /runs/{id}/sources`), never from the model; each
 * shows its domain and opens in a new tab, without telling the site where it came from.
 */
export function Sources({ runId, sources }: { runId: string; sources: Source[] }) {
  const readNews = sources.some((source) => source.tool === 'get_news');
  const articles = useQuery({
    queryKey: ['sources', runId],
    queryFn: () => getRunSources(runId),
    enabled: readNews,
    staleTime: Infinity, // a finished run's sources don't change
  });

  return (
    <section className={styles.sources} aria-label="Sources">
      <h3 className={styles.heading}>Sources</h3>
      <ol className={styles.sourceList}>
        {sources.map((source) => (
          <li key={source.callId}>
            <span className={styles.kind}>{source.label}</span>{' '}
            {source.detail && <span className={styles.detail}>{source.detail}</span>}
            {source.tool === 'get_news' && (
              <ul className={styles.articles}>
                {articles.isError && <li className={styles.note}>Couldn&apos;t load the links.</li>}
                {(articles.data ?? [])
                  .filter((article) => source.detail.startsWith(article.symbol))
                  .map((article) => (
                    <li key={article.url}>
                      <a href={article.url} target="_blank" rel="noopener noreferrer">
                        {article.title}
                      </a>{' '}
                      <span className={styles.detail}>
                        {article.domain} ↗ · {article.publisher} ·{' '}
                        {article.publishedAt.slice(0, 10)}
                      </span>
                    </li>
                  ))}
              </ul>
            )}
          </li>
        ))}
      </ol>
    </section>
  );
}
