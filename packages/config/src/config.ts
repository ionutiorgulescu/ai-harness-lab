import { z } from 'zod';

/**
 * Runtime configuration, validated once at process start-up.
 *
 * Design:
 * - The environment is the single source of configuration (12-factor). Loading the
 *   `.env` file is the entrypoint's job (`node --env-file-if-exists=.env`), so this
 *   module stays a pure function of its input and is trivial to test.
 * - Validation fails fast and reports every problem at once, by variable name.
 *   Error messages never contain values, so secrets cannot leak into logs.
 * - The flat `UPPER_SNAKE` environment is mapped to a nested, typed, frozen object.
 */

const port = z.coerce.number().int().min(1).max(65_535);

/** http(s) URL without a trailing slash, so callers can safely append paths. */
const httpUrl = z.url({ protocol: /^https?$/ }).transform((url) => url.replace(/\/+$/, ''));

const nonEmpty = z.string().min(1);

const envSchema = z.object({
  NODE_ENV: z.enum(['development', 'test', 'production']).default('development'),
  LOG_LEVEL: z.enum(['fatal', 'error', 'warn', 'info', 'debug', 'trace']).default('info'),

  // Defaults match infra/docker-compose.yml.
  POSTGRES_HOST: nonEmpty.default('127.0.0.1'),
  POSTGRES_PORT: port.default(5433),
  POSTGRES_USER: nonEmpty.default('harness'),
  POSTGRES_PASSWORD: nonEmpty.default('harness'),
  POSTGRES_DB: nonEmpty.default('harness'),

  REDIS_HOST: nonEmpty.default('127.0.0.1'),
  REDIS_PORT: port.default(6380),

  OLLAMA_BASE_URL: httpUrl.default('http://127.0.0.1:11434'),
  /** Default model for agent runs (ADR 0007). Evals choose their own models. */
  OLLAMA_MODEL: nonEmpty.default('qwen3:8b'),

  LOCALSTACK_ENDPOINT: httpUrl.default('http://127.0.0.1:4566'),
  AWS_REGION: nonEmpty.default('us-east-1'),
  LOCALSTACK_AUTH_TOKEN: nonEmpty.optional(),
});

export const configSchema = envSchema.transform((env) => ({
  nodeEnv: env.NODE_ENV,
  logLevel: env.LOG_LEVEL,
  postgres: {
    host: env.POSTGRES_HOST,
    port: env.POSTGRES_PORT,
    user: env.POSTGRES_USER,
    password: env.POSTGRES_PASSWORD,
    database: env.POSTGRES_DB,
    url: `postgres://${encodeURIComponent(env.POSTGRES_USER)}:${encodeURIComponent(env.POSTGRES_PASSWORD)}@${env.POSTGRES_HOST}:${env.POSTGRES_PORT}/${encodeURIComponent(env.POSTGRES_DB)}`,
  },
  redis: {
    host: env.REDIS_HOST,
    port: env.REDIS_PORT,
  },
  ollama: {
    baseUrl: env.OLLAMA_BASE_URL,
    model: env.OLLAMA_MODEL,
  },
  localstack: {
    endpoint: env.LOCALSTACK_ENDPOINT,
    region: env.AWS_REGION,
    authToken: env.LOCALSTACK_AUTH_TOKEN,
  },
}));

export type Config = z.output<typeof configSchema>;

export interface ConfigIssue {
  /** Environment variable name, e.g. `POSTGRES_PORT`. */
  readonly variable: string;
  readonly message: string;
}

export class ConfigError extends Error {
  readonly issues: readonly ConfigIssue[];

  constructor(issues: readonly ConfigIssue[]) {
    const lines = issues.map((issue) => `  - ${issue.variable}: ${issue.message}`);
    super(`Invalid configuration (${issues.length} problem(s)):\n${lines.join('\n')}`);
    this.name = 'ConfigError';
    this.issues = issues;
  }
}

/**
 * Validates environment variables and returns the typed, frozen configuration.
 * Empty strings are treated as unset, so `FOO=` in a `.env` file falls back to the default.
 *
 * @throws {ConfigError} listing every invalid variable.
 */
export function loadConfig(
  env: Readonly<Record<string, string | undefined>> = process.env,
): Config {
  const provided = Object.fromEntries(
    Object.entries(env).filter(([, value]) => value !== undefined && value !== ''),
  );

  const result = configSchema.safeParse(provided);
  if (!result.success) {
    throw new ConfigError(
      result.error.issues.map((issue) => ({
        variable: issue.path.map(String).join('.') || '(root)',
        message: issue.message,
      })),
    );
  }
  return deepFreeze(result.data);
}

const REDACTED = '***';

/** Copy of the config that is safe to log: credentials are masked. */
export function redactConfig(config: Config): Config {
  return {
    ...config,
    postgres: {
      ...config.postgres,
      password: REDACTED,
      url: config.postgres.url.replace(/:[^:@/]*@/, `:${REDACTED}@`),
    },
    localstack: {
      ...config.localstack,
      authToken: config.localstack.authToken === undefined ? undefined : REDACTED,
    },
  };
}

function deepFreeze<T>(value: T): T {
  if (value !== null && typeof value === 'object') {
    for (const child of Object.values(value)) {
      deepFreeze(child);
    }
    Object.freeze(value);
  }
  return value;
}
