// Only the opt-in timing run holds the browser thread for an entire matrix.
if (process.env.MAPS_FEATURE_BENCHMARK === '1') {
    config.client.featureBenchmarkSeed = Number(process.env.MAPS_FEATURE_SEED || 1);
    config.client.mocha = { ...config.client.mocha, timeout: 300000 };
    config.browserNoActivityTimeout = 300000;
    config.pingTimeout = 300000;
    config.customHeaders = [...(config.customHeaders || []),
        { match: '.*', name: 'Cross-Origin-Opener-Policy', value: 'same-origin' },
        { match: '.*', name: 'Cross-Origin-Embedder-Policy', value: 'require-corp' }];
}
