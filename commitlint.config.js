/** Conventional Commits: https://www.conventionalcommits.org */
export default {
  extends: ['@commitlint/config-conventional'],
  rules: {
    // Scopes match workspace areas, e.g. feat(core): ..., fix(worker): ...
    'scope-enum': [
      2,
      'always',
      [
        'core',
        'config',
        'providers',
        'tools',
        'market-data',
        'db',
        'evals',
        'api',
        'worker',
        'web',
        'cli',
        'lambdas',
        'infra',
        'ci',
        'deps',
        'docs',
      ],
    ],
    'body-max-line-length': [1, 'always', 100],
  },
};
