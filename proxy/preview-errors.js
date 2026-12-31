const { Transform, pipeline } = require('node:stream');
const { createGunzip, createInflate, createBrotliDecompress } = require('node:zlib');

const ERROR_REPORTER_PATH = '/__prompt2app/preview-errors.js';
const ACTIVITY_PATH = '/__prompt2app/activity';
const MAX_HTML_BYTES = 2 * 1024 * 1024;

// This function executes in the browser inside the generated application's iframe.
function installPreviewErrorReporter(allowedParentOrigins) {
    // Only real interaction or opening the preview refreshes its inactivity timeout.
    // A timer or an HMR WebSocket would keep an abandoned tab alive indefinitely.
    let lastActivity = -Infinity;
    function reportActivity(event) {
        if (event && !event.isTrusted) return;
        if (document.visibilityState === 'hidden' || Date.now() - lastActivity < 1000) return;
        lastActivity = Date.now();
        fetch('/__prompt2app/activity', { method: 'POST', credentials: 'omit', keepalive: true }).catch(() => {});
    }
    reportActivity();
    window.addEventListener('pointerdown', reportActivity, true);
    window.addEventListener('keydown', reportActivity, true);
    window.addEventListener('focus', reportActivity);

    if (window.parent === window) return;

    // The iframe and editor have different origins. Only send diagnostics to a known editor.
    // ancestorOrigins is available in Chromium; document.referrer covers ordinary iframe loads.
    let parentOrigin;
    try {
        parentOrigin = window.location.ancestorOrigins?.[0] || new URL(document.referrer).origin;
    } catch {
        return;
    }
    if (!allowedParentOrigins.includes(parentOrigin)) return;

    function reportError(subType, payload) {
        if (typeof payload.message !== 'string' || !payload.message) return;

        // postMessage is how the iframe communicates across origins with PreviewPanel.tsx.
        // Match the message structure that the existing frontend listener expects.
        window.parent.postMessage({
            type: 'PreviewError',
            subType,
            payload: {
                message: payload.message.slice(0, 4000),
                source: typeof payload.source === 'string' ? payload.source.slice(0, 500) : undefined,
                lineno: Number.isInteger(payload.lineno) ? payload.lineno : undefined,
                stack: typeof payload.stack === 'string' ? payload.stack.slice(0, 6000) : undefined
            }
        }, parentOrigin);
    }

    // Uncaught synchronous JavaScript errors, including errors in React event handlers.
    // Capture script-loading errors too, which can occur before the React app mounts.
    window.addEventListener('error', event => {
        if (typeof event.message === 'string') {
            reportError('Runtime Error', {
                message: event.message,
                source: event.filename,
                lineno: event.lineno,
                stack: event.error?.stack
            });
        } else if (event.target?.tagName === 'SCRIPT') {
            reportError('Script Load Error', {
                message: 'Failed to load script: ' + event.target.src,
                source: event.target.src
            });
        }
    }, true);

    // An async function or Promise can reject without triggering the normal error event.
    window.addEventListener('unhandledrejection', event => {
        const reason = event.reason;
        reportError('Unhandled Promise Rejection', {
            message: reason instanceof Error ? reason.message : String(reason ?? 'Unhandled promise rejection'),
            stack: reason instanceof Error ? reason.stack : undefined
        });
    });
}

function createPreviewErrorScript(allowedParentOrigins) {
    // Serialize the browser function and its configuration into plain JavaScript.
    return `(${installPreviewErrorReporter.toString()})(${JSON.stringify(allowedParentOrigins)});`;
}

function isPreviewDocumentRequest(request) {
    const destination = request.headers['sec-fetch-dest'];
    return request.method === 'GET' && (destination === 'document' || destination === 'iframe'
        || (request.headers.accept || '').includes('text/html'));
}

function injectErrorReporter(html) {
    const scriptTag = `\n<script src="${ERROR_REPORTER_PATH}"></script>\n`;
    // Insert a blocking script at the beginning of <head>, before Vite/React modules run.
    const head = /<head\b[^>]*>/i.exec(html);
    const doctype = /^\s*<!doctype[^>]*>/i.exec(html);
    const insertionIndex = head ? head.index + head[0].length : (doctype?.[0].length || 0);
    return html.slice(0, insertionIndex) + scriptTag + html.slice(insertionIndex);
}

function createHtmlInjectionStream() {
    let chunks = [];
    let bytes = 0;
    let bypass = false;

    return new Transform({
        transform(chunk, encoding, callback) {
            if (bypass) return callback(null, chunk);
            chunks.push(chunk);
            bytes += chunk.length;

            // Preview HTML is normally small. Stream oversized documents unchanged so one
            // generated application cannot make the shared proxy buffer unlimited data.
            if (bytes > MAX_HTML_BYTES) {
                bypass = true;
                const buffered = Buffer.concat(chunks);
                chunks = [];
                return callback(null, buffered);
            }
            callback();
        },
        flush(callback) {
            if (bypass) return callback();
            callback(null, injectErrorReporter(Buffer.concat(chunks).toString('utf8')));
        }
    });
}

function forwardPreviewDocument(proxyResponse, response) {
    const contentType = proxyResponse.headers['content-type'] || '';
    const encoding = proxyResponse.headers['content-encoding'] || 'identity';
    const decoders = { gzip: createGunzip, deflate: createInflate, br: createBrotliDecompress };
    const canInject = proxyResponse.statusCode === 200 && /^text\/html\b/i.test(contentType)
        && (encoding === 'identity' || Object.hasOwn(decoders, encoding));
    const headers = { ...proxyResponse.headers };
    const streams = [proxyResponse];

    if (canInject) {
        // The HTML body changes, so its previous length, compression and cache validators
        // are no longer valid. Other response headers (including CSP) remain intact.
        delete headers['content-length'];
        delete headers['content-encoding'];
        delete headers['transfer-encoding'];
        delete headers.etag;
        delete headers['last-modified'];
        headers['cache-control'] = 'no-store';
        if (encoding !== 'identity') streams.push(decoders[encoding]());
        streams.push(createHtmlInjectionStream());
    }

    response.writeHead(proxyResponse.statusCode, headers);
    // pipeline forwards data with backpressure and closes streams when a connection fails.
    pipeline([...streams, response], error => {
        if (error) console.error('Preview document forwarding failed:', error.message);
    });
}

module.exports = { ERROR_REPORTER_PATH, ACTIVITY_PATH, createPreviewErrorScript, isPreviewDocumentRequest, forwardPreviewDocument };
