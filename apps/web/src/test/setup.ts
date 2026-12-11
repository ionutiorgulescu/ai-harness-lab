import '@testing-library/jest-dom/vitest';
import { cleanup } from '@testing-library/react';
import { afterEach } from 'vitest';

afterEach(cleanup);

// jsdom has <dialog> but none of its methods: enough of them for the tests. The browser adds what
// matters here and jsdom can't show (top layer, inert page, Esc, focus given back). Script tests
// run in plain Node, with no DOM to patch.
if ('HTMLDialogElement' in globalThis) {
  Object.defineProperties(HTMLDialogElement.prototype, {
    showModal: {
      value(this: HTMLDialogElement) {
        this.open = true;
        this.querySelector<HTMLElement>('button, input, textarea, select, [tabindex]')?.focus();
      },
    },
    close: {
      value(this: HTMLDialogElement, returnValue?: string) {
        if (!this.open) return;
        if (returnValue !== undefined) this.returnValue = returnValue;
        this.open = false;
        this.dispatchEvent(new Event('close'));
      },
    },
  });
}
