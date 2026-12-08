import { describe, expect, it } from 'vitest';

import { ConfigError, loadConfig, redactConfig } from './config.js';

/** Runs `loadConfig` and returns the ConfigError it throws, failing the test if it doesn't. */
function expectConfigError(env: Record<string, string>): ConfigError {
  try {
    loadConfig(env);
  } catch (error) {
    expect(error).toBeInstanceOf(ConfigError);
    return error as ConfigError;
  }
  throw new Error('Expected loadConfig to throw a ConfigError');
}

describe('loadConfig', () => {
  it('falls back to local development defaults that match docker compose', () => {
    const config = loadConfig({});

    expect(config).toEqual({
      nodeEnv: 'development',
      logLevel: 'info',
      postgres: {
        host: '127.0.0.1',
        port: 5433,
        user: 'harness',
        password: 'harness',
        database: 'harness',
        url: 'postgres://harness:harness@127.0.0.1:5433/harness',
      },
      redis: { host: '127.0.0.1', port: 6380 },
      ollama: { baseUrl: 'http://127.0.0.1:11434', model: 'qwen3:8b' },
      localstack: { endpoint: 'http://127.0.0.1:4566', region: 'us-east-1', authToken: undefined },
    });
  });

  it('reads variables and coerces numeric strings', () => {
    const config = loadConfig({
      NODE_ENV: 'test',
      POSTGRES_PORT: '6000',
      REDIS_PORT: '6001',
      OLLAMA_BASE_URL: 'http://ollama.local:11434/',
      OLLAMA_MODEL: 'qwen3.8:27b',
    });

    expect(config.nodeEnv).toBe('test');
    expect(config.postgres.port).toBe(6000);
    expect(config.redis.port).toBe(6001);
    expect(config.ollama.baseUrl).toBe('http://ollama.local:11434');
    expect(config.ollama.model).toBe('qwen3.8:27b');
  });

  it('treats empty strings as unset', () => {
    const config = loadConfig({ POSTGRES_PORT: '', LOCALSTACK_AUTH_TOKEN: '' });

    expect(config.postgres.port).toBe(5433);
    expect(config.localstack.authToken).toBeUndefined();
  });

  it('ignores unrelated environment variables', () => {
    const config = loadConfig({ PATH: '/usr/bin', HOME: '/home/someone' });

    expect(config).not.toHaveProperty('PATH');
  });

  it('reports every invalid variable at once', () => {
    const error = expectConfigError({
      POSTGRES_PORT: '70000',
      LOG_LEVEL: 'verbose',
      OLLAMA_BASE_URL: 'not-a-url',
    });

    expect(error.issues.map((issue) => issue.variable).sort()).toEqual([
      'LOG_LEVEL',
      'OLLAMA_BASE_URL',
      'POSTGRES_PORT',
    ]);
    expect(error.message).toContain('Invalid configuration (3 problem(s))');
  });

  it('rejects non-http URLs', () => {
    const error = expectConfigError({ LOCALSTACK_ENDPOINT: 'ftp://127.0.0.1:4566' });

    expect(error.issues[0]?.variable).toBe('LOCALSTACK_ENDPOINT');
  });

  it('never includes secret values in error messages', () => {
    const error = expectConfigError({
      POSTGRES_PASSWORD: 'super-secret-password',
      LOCALSTACK_AUTH_TOKEN: 'ls-secret-token',
      POSTGRES_PORT: 'not-a-port',
    });

    expect(error.message).not.toContain('super-secret-password');
    expect(error.message).not.toContain('ls-secret-token');
  });

  it('URL-encodes credentials in the connection string', () => {
    const config = loadConfig({ POSTGRES_USER: 'app user', POSTGRES_PASSWORD: 'p@ss/word:1' });

    expect(config.postgres.url).toBe(
      'postgres://app%20user:p%40ss%2Fword%3A1@127.0.0.1:5433/harness',
    );
  });

  it('returns a deeply frozen object', () => {
    const config = loadConfig({});

    expect(Object.isFrozen(config)).toBe(true);
    expect(Object.isFrozen(config.postgres)).toBe(true);
    expect(() => {
      (config.postgres as { port: number }).port = 1;
    }).toThrow(TypeError);
  });
});

describe('redactConfig', () => {
  it('masks credentials and keeps everything else', () => {
    const config = loadConfig({
      POSTGRES_PASSWORD: 'super-secret-password',
      LOCALSTACK_AUTH_TOKEN: 'ls-secret-token',
    });

    const redacted = redactConfig(config);

    expect(redacted.postgres.password).toBe('***');
    expect(redacted.postgres.url).toBe('postgres://harness:***@127.0.0.1:5433/harness');
    expect(redacted.localstack.authToken).toBe('***');
    expect(redacted.redis).toEqual(config.redis);
    expect(JSON.stringify(redacted)).not.toMatch(/super-secret-password|ls-secret-token/);
  });

  it('leaves an unset token unset', () => {
    expect(redactConfig(loadConfig({})).localstack.authToken).toBeUndefined();
  });
});
