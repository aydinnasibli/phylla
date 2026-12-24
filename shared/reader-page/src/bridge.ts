// Talking to the reader screen. The native screen calls window.__phylla(message)
// (evaluateJavaScript / evaluateJavascript); the page answers through the
// message handler each platform installs: webkit.messageHandlers.phylla on iOS,
// the PhyllaHost JavaScript interface on Android.

import type { FromPage, ToPage } from './protocol';

type Poster = { postMessage(data: string): void };
type Host = { webkit?: { messageHandlers?: { phylla?: Poster } }; PhyllaHost?: Poster; __phylla?: (m: ToPage) => void };

export function send(m: FromPage) {
  const host = window as unknown as Host;
  const data = JSON.stringify(m);
  if (host.webkit?.messageHandlers?.phylla) host.webkit.messageHandlers.phylla.postMessage(data);
  else host.PhyllaHost?.postMessage(data);
}

export function listen(handle: (m: ToPage) => void) {
  (window as unknown as Host).__phylla = (m) => {
    try {
      handle(m);
    } catch (e) {
      send({ t: 'error', message: e instanceof Error ? `${e.message}\n${e.stack ?? ''}` : String(e) });
    }
  };
  window.addEventListener('error', (e) => send({ t: 'error', message: `${e.message} (${e.filename}:${e.lineno})` }));
  window.addEventListener('unhandledrejection', (e) => send({ t: 'error', message: String((e as PromiseRejectionEvent).reason) }));
}
