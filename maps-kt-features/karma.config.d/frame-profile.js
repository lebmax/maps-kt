// Attach to this worker's Chrome before Karma loads the test iframe. The Kotlin
// fixture brackets just the warmed frame blocks with console.profile/profileEnd.
if (process.env.MAPS_FEATURE_BENCHMARK === '1' && process.env.MAPS_FRAME_PROFILE_DIR) {
    const fs = require('node:fs');
    const path = require('node:path');
    const out = process.env.MAPS_FRAME_PROFILE_DIR;
    const chromeDir = path.join(out, 'chrome');
    config.client.frameCpuProfile = true;
    config.customLaunchers.FrameProfileChrome = {
        base: 'ChromeHeadless', chromeDataDir: chromeDir,
        flags: ['--remote-debugging-address=127.0.0.1', '--remote-debugging-port=0'],
    };
    config.browsers = ['FrameProfileChrome'];

    async function attach(host) {
        const port = Number(fs.readFileSync(path.join(chromeDir, 'DevToolsActivePort'), 'utf8').split('\n')[0]);
        const targets = await (await fetch('http://127.0.0.1:' + port + '/json/list')).json();
        const page = targets.find(t => t.type === 'page' && new URL(t.url).host === host);
        if (!page) throw Error('Karma page target not found');
        const ws = new WebSocket(page.webSocketDebuggerUrl);
        await new Promise((ok, fail) => { ws.onopen = ok; ws.onerror = fail; });
        const pending = new Map();
        let sequence = 0;
        function call(method, params = {}) {
            return new Promise((ok, fail) => {
                const id = ++sequence;
                pending.set(id, {ok, fail});
                ws.send(JSON.stringify({id, method, params}));
            });
        }
        ws.onmessage = ({data}) => {
            const m = JSON.parse(data);
            if (pending.has(m.id)) {
                const {ok, fail} = pending.get(m.id);
                pending.delete(m.id);
                if (m.error) fail(Error(m.error.message)); else ok(m.result);
            } else if (m.method === 'Profiler.consoleProfileFinished') {
                const {title, profile} = m.params;
                if (/^frame-(100|1000|10000)-[0-3]$/.test(title)) {
                    fs.writeFileSync(path.join(out, title + '.cpuprofile'), JSON.stringify(profile), {flag: 'wx'});
                }
            }
        };
        await call('Runtime.enable');
        await call('Profiler.enable');
        await call('Profiler.setSamplingInterval', {interval: 1000});
        fs.writeFileSync(path.join(out, 'cdp.json'), JSON.stringify(await call('Browser.getVersion')));
    }

    let ready;
    config.plugins.push({'middleware:frame-profile': ['factory', function frameProfileMiddleware() {
        return (req, res, next) => {
            if (req.url.split('?')[0] !== '/context.html') return next();
            ready ??= attach(req.headers.host);
            ready.then(() => next(), error => {
                console.error('Cannot attach frame profiler:', error);
                res.writeHead(500).end(String(error));
            });
        };
    }]});
    config.beforeMiddleware = ['frame-profile', ...(config.beforeMiddleware || [])];
}
