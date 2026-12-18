const paths = {
  search: "M17 10a7 7 0 1 1-14 0 7 7 0 1 1 14 0m-2 5 6 6",
  eye: "M2 12Q12 -3 22 12Q12 27 2 12M15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0",
  question: "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M9 9a3 3 0 1 1 4 3q-1 0-1 2m0 3v.1",
  swap: "M3 8h17l-4-4M21 16H4l4 4",
  tuning: "M3 7h7m4 0h7M3 17h3m4 0h11M14 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0M10 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0",
  file: "M5 3h9l5 5v13H5z M14 3v6h5 M9 13h6m-6 4h4",
  project: "M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z",
  folder: "M3 6a2 2 0 0 1 2-2h5l2 3h7a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z M3 10h18",
  branch: "M6 3v12 M9 18a3 3 0 1 1-6 0 3 3 0 1 1 6 0 M21 6a3 3 0 1 1-6 0 3 3 0 1 1 6 0 M18 9q0 9-9 9",
  book: "M12 6Q7 3 2 5v14q5-2 10 1 5-3 10-1V5q-5-2-10 1v14",
  graph: "M9 3h6v5H9z M2 16h6v5H2z M16 16h6v5h-6z M12 8v4m-7 4v-4h14v4",
  diff: "M6 3h9l5 5v13H4V3z M14 3v6h6 M8 10h4m-2-2v4m-2 4h6",
  history: "M3 10a9 9 0 1 1 1 7 M3 4v6h6 M12 7v6l3 2",
  code: "M7 7l-5 5 5 5m10-10 5 5-5 5m-3-14-4 18",
  down: "m6 9 6 6 6-6",
  next: "m9 6 6 6-6 6",
  arrow: "M4 12h16m-6-6 6 6-6 6",
  back: "M20 12H4m6-6-6 6 6 6",
  close: "m6 6 12 12M6 18 18 6",
  add: "M5 12h14m-7-7v14",
  minus: "M5 12h14",
  fit: "M4 9V4h5m6 0h5v5m0 6v5h-5M9 20H4v-5",
  enter: "M4 12h12l-5-5m5 5-5 5 M14 3h6v18h-6",
  db: "M4 6a8 3 0 1 0 16 0 8 3 0 1 0-16 0 M4 6v12a8 3 0 1 0 16 0V6 M4 12a8 3 0 1 0 16 0",
  message: "M4 4h16a1 1 0 0 1 1 1v12H9l-6 4V5a1 1 0 0 1 1-1 M8 9h8m-8 4h5",
  draft: "M12 5H5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-7 M17 3l4 4-10 10-5 1 1-5z",
  link: "M10 14l4-4 M8 11l-3 3a4 4 0 1 0 5 6l4-4 M16 13l3-3a4 4 0 1 0-5-6l-4 4",
  layers: "m2 8 10-5 10 5-10 5z M2 12l10 5 10-5M2 16l10 5 10-5",
  import: "M12 3v12m-5-5 5 5 5-5M3 15v5h18v-5",
  check: "M4 12l5 5L20 6",
  clock: "M22 12a10 10 0 1 1-20 0 10 10 0 1 1 20 0 M12 6v6l4 2",
  test: "M8 3h8m-6 0v7L4 19q-1 2 2 2h12q3 0 2-2l-6-9V3 M8 14h8",
  alert: "M11 4q1-2 2 0l9 16H2z M12 9v4m0 3v.5",
  target: "M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0 M16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0",
  panel: "M3 4h18v16H3z M15 4v16",
} as const;

export type Glyph = keyof typeof paths;

export function Icon({ name, size = 16 }: { name: Glyph; size?: number }) {
  return <svg aria-hidden="true" width={size} height={size} viewBox="0 0 24 24" fill="none"
    stroke="currentColor" strokeWidth="1.7" strokeLinecap="round" strokeLinejoin="round">
    <path d={paths[name]} />
  </svg>;
}

export function Brand() {
  return <b className="lp-brand">
    <svg aria-hidden="true" width="26" height="26" viewBox="0 0 26 26">
      <path fill="#b9abff" d="M3 5 13 1 8 21 0 24Z" />
      <path fill="#9173fa" d="M0 24 9 15H26L17 24Z" />
      <path fill="#e0d8ff" d="M15 12 18 2H26L23 12Z" />
    </svg>
    Lessplain
  </b>;
}
