export function canAnimate(el:HTMLElement) {
  return !!el.closest('[data-motion=true]') && !!el.animate &&
    !!window.matchMedia?.("(prefers-reduced-motion: no-preference)").matches;
}
