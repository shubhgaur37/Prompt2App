const assert = require('node:assert/strict');
const http = require('node:http');
const { once } = require('node:events');
const { test } = require('node:test');
const { runInNewContext } = require('node:vm');
const { gzipSync } = require('node:zlib');
const { createPreviewServer, renewPreviewActivity } = require('./index');
const { createPreviewErrorScript, ERROR_REPORTER_PATH, ACTIVITY_PATH } = require('./preview-errors');

function browserContext(parentOrigin) {
    const listeners = new Map();
    const messages = [];
    const activity = [];
    const window = {
        parent: { postMessage: (message, origin) => messages.push({ message, origin }) },
        location: { ancestorOrigins: [parentOrigin] },
        addEventListener: (name, callback) => listeners.set(name, callback)
    };
    runInNewContext(createPreviewErrorScript(['http://localhost:5173', 'http://localhost:5174']), {
        window, document: { referrer: parentOrigin, visibilityState: 'visible' }, Error, URL,
        fetch: (path) => { activity.push(path); return Promise.resolve(); }
    });
    return { listeners, messages, activity };
}

test('reports runtime exceptions and unhandled promise rejections to the editor', () => {
    const { listeners, messages } = browserContext('http://localhost:5173');
    listeners.get('error')({
        message: 'crypto.randomUUID is not a function', filename: '/src/App.tsx', lineno: 12,
        error: new TypeError('crypto.randomUUID is not a function')
    });
    listeners.get('unhandledrejection')({ reason: new Error('Request failed') });

    assert.equal(messages.length, 2);
    assert.equal(messages[0].origin, 'http://localhost:5173');
    assert.equal(messages[0].message.type, 'PreviewError');
    assert.equal(messages[0].message.payload.source, '/src/App.tsx');
    assert.equal(messages[0].message.payload.lineno, 12);
    assert.match(messages[0].message.payload.stack, /randomUUID/);
    assert.equal(messages[1].message.subType, 'Unhandled Promise Rejection');
    assert.equal(messages[1].message.payload.message, 'Request failed');
});

test('does not install error reporting for an unlisted parent origin', () => {
    const { listeners, messages } = browserContext('https://other.example');
    assert.equal(listeners.has('error'), false);
    assert.equal(listeners.has('unhandledrejection'), false);
    assert.equal(messages.length, 0);
});

test('activity is reported when opening a preview but not from synthetic events', () => {
    const { listeners, activity } = browserContext('http://localhost:5173');
    assert.deepEqual(activity, [ACTIVITY_PATH]);
    listeners.get('pointerdown')({ isTrusted: false });
    assert.equal(activity.length, 1);
});

test('all preview activity renewals read the same shared timeout', async () => {
    const keys = [];
    const redis = { eval: async (script, count, ...args) => {
        assert.equal(count, 2);
        assert.match(script, /GETEX/);
        assert.doesNotMatch(script, /redis\.call\('SET'/);
        keys.push(args);
        return args[0] === 'route:project-3.localhost' ? 1 : 0;
    } };
    assert.equal(await renewPreviewActivity(redis, 'project-3.localhost'), true);
    assert.equal(await renewPreviewActivity(redis, 'project-4.localhost'), false);
    assert.deepEqual(keys, [
        ['route:project-3.localhost', 'preview:inactivity-timeout-seconds'],
        ['route:project-4.localhost', 'preview:inactivity-timeout-seconds'],
    ]);
});

test('activity endpoint refreshes only the requested existing preview', async t => {
    const renewed = [];
    const server = createPreviewServer(async () => { throw new Error('Unexpected upstream request'); }, undefined, async host => {
        renewed.push(host);
        return host === 'project-3.localhost';
    });
    const port = await listen(server, t);
    const renew = hostname => new Promise((resolve, reject) => {
        const request = http.request({ hostname: '127.0.0.1', port, path: ACTIVITY_PATH,
            method: 'POST', headers: { Host: `${hostname}:8090` } }, response => {
            response.resume();
            response.on('end', () => resolve(response.statusCode));
        });
        request.on('error', reject);
        request.end();
    });
    assert.equal(await renew('project-3.localhost'), 204);
    assert.equal(await renew('project-4.localhost'), 404);
    assert.deepEqual(renewed, ['project-3.localhost', 'project-4.localhost']);
});

async function listen(server, context) {
    server.listen(0, '127.0.0.1');
    await once(server, 'listening');
    context.after(() => new Promise(resolve => server.close(resolve)));
    return server.address().port;
}

test('injects the reporter before app code, serves it locally and forwards assets unchanged', async t => {
    const html = '<!doctype html><html><head><script type="module" src="/src/main.tsx"></script></head><body></body></html>';
    const upstreamRequests = [];
    const vite = http.createServer((req, res) => {
        upstreamRequests.push(req.url);
        if (req.url === '/src/main.tsx') {
            res.writeHead(200, { 'Content-Type': 'application/javascript', ETag: 'asset-etag' });
            return res.end('console.log("app");');
        }
        if (req.url === '/api/status') {
            res.writeHead(200, { 'Content-Type': 'application/json' });
            return res.end('{"ok":true}');
        }
        if (req.headers['if-none-match']) {
            res.writeHead(304);
            return res.end();
        }
        const compressed = req.url === '/compressed';
        const body = compressed ? gzipSync(html) : html;
        const headers = { 'Content-Type': 'text/html', 'Content-Length': Buffer.byteLength(body), ETag: 'old-etag' };
        if (compressed) headers['Content-Encoding'] = 'gzip';
        res.writeHead(200, headers);
        res.end(body);
    });
    const vitePort = await listen(vite, t);
    const proxyServer = createPreviewServer(async () => `127.0.0.1:${vitePort}`, ['http://localhost:5173']);
    const proxyPort = await listen(proxyServer, t);
    const baseUrl = `http://127.0.0.1:${proxyPort}`;

    const document = await fetch(baseUrl + '/', { headers: { Accept: 'text/html', 'If-None-Match': 'old-etag' } });
    assert.equal(document.status, 200);
    assert.equal(document.headers.get('etag'), null);
    assert.equal(document.headers.get('cache-control'), 'no-store');
    const documentBody = await document.text();
    assert.ok(documentBody.indexOf(ERROR_REPORTER_PATH) > 0);
    assert.ok(documentBody.indexOf(ERROR_REPORTER_PATH) < documentBody.indexOf('/src/main.tsx'));

    const script = await fetch(baseUrl + ERROR_REPORTER_PATH);
    assert.match(script.headers.get('content-type'), /javascript/);
    assert.match(await script.text(), /PreviewError/);
    assert.ok(!upstreamRequests.includes(ERROR_REPORTER_PATH));

    const asset = await fetch(baseUrl + '/src/main.tsx');
    assert.equal(asset.headers.get('etag'), 'asset-etag');
    assert.equal(await asset.text(), 'console.log("app");');

    const api = await fetch(baseUrl + '/api/status', { headers: { Accept: 'text/html' } });
    assert.equal(await api.text(), '{"ok":true}');

    const compressed = await fetch(baseUrl + '/compressed', { headers: { Accept: 'text/html' } });
    assert.equal(compressed.headers.get('content-encoding'), null);
    assert.ok((await compressed.text()).includes(ERROR_REPORTER_PATH));
});
