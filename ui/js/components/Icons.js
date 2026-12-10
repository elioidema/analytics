import { html } from "../../vendor/htm-preact.mjs";

export function PencilIcon({ size = 13 } = {}) {
  return html`
    <svg
      width=${size}
      height=${size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="2"
      stroke-linecap="round"
      stroke-linejoin="round"
      aria-hidden="true"
    >
      <path d="M12 20h9" />
      <path d="M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z" />
    </svg>
  `;
}

export function TrashIcon({ size = 14 } = {}) {
  return html`
    <svg
      width=${size}
      height=${size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="2"
      stroke-linecap="round"
      stroke-linejoin="round"
      aria-hidden="true"
    >
      <polyline points="3 6 5 6 21 6" />
      <path d="M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6" />
      <path d="M10 11v6" />
      <path d="M14 11v6" />
      <path d="M9 6V4a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2" />
    </svg>
  `;
}

export function SortDescIcon({ size = 11 } = {}) {
  return html`
    <svg
      width=${size}
      height=${size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      stroke-width="1.8"
      stroke-linecap="round"
      stroke-linejoin="round"
      aria-hidden="true"
    >
      <path d="M3 4h10" />
      <path d="M3 8h7" />
      <path d="M3 12h4" />
      <path d="M12.5 7.5v5.5" />
      <path d="M10.5 11l2 2 2-2" />
    </svg>
  `;
}

export function PlusIcon({ size = 12 } = {}) {
  return html`
    <svg
      width=${size}
      height=${size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      stroke-width="2.1"
      stroke-linecap="round"
      aria-hidden="true"
    >
      <path d="M8 3.2v9.6" />
      <path d="M3.2 8h9.6" />
    </svg>
  `;
}

export function ClearIcon({ size = 12 } = {}) {
  return html`
    <svg
      width=${size}
      height=${size}
      viewBox="0 0 16 16"
      fill="none"
      stroke="currentColor"
      stroke-width="2"
      stroke-linecap="round"
      aria-hidden="true"
    >
      <path d="M4 4l8 8" />
      <path d="M12 4l-8 8" />
    </svg>
  `;
}
