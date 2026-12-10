/** Conventional Commits: https://www.conventionalcommits.org */
export default {
  extends: ['@commitlint/config-conventional'],
  rules: {
    // Scopes name the part of the repository a commit changes, e.g. feat(api): ..., fix(ai): ...
    // The scope is optional: leave it out for changes that span several areas.
    'scope-enum': [
      2,
      'always',
      [
        'api', // services/api — Java control plane
        'ai', // services/ai — Python model gateway
        'sandbox', // services/sandbox — the image the agent's code runs in
        'web', // apps/web — React UI
        'market-data', // packages/market-data — snapshot downloader and contract
        'contracts', // contracts/ — OpenAPI and JSON Schema files
        'lambdas', // lambdas/ — LocalStack functions
        'evals', // eval sets and runner
        'infra', // infra/ — Docker Compose, LocalStack
        'ci', // .github/
        'deps', // dependency updates
        'deps-dev', // development-only dependency updates (Dependabot's scope for them)
        'docs', // docs/, README
      ],
    ],
    'body-max-line-length': [1, 'always', 100],
  },
};
