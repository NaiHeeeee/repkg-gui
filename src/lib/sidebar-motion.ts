export const SIDEBAR_MOTION_DURATION = 280;
export const SIDEBAR_MOTION_EASING = 'cubic-bezier(0.22, 1, 0.36, 1)';

export interface FlipRect {
  left: number;
  top: number;
  width: number;
  height: number;
}

export interface FlipTransform {
  dx: number;
  dy: number;
  sx: number;
  sy: number;
  scale: boolean;
}

interface TrackedTarget {
  el: HTMLElement;
  rect: FlipRect;
  scale: boolean;
}

export interface SidebarFlipSnapshot {
  targets: TrackedTarget[];
}

const activeAnimations = new Set<Animation>();

export function computeFlipTransform(first: FlipRect, last: FlipRect, allowScale: boolean): FlipTransform | null {
  const dx = first.left - last.left;
  const dy = first.top - last.top;
  const sx = allowScale && last.width > 0 ? first.width / last.width : 1;
  const sy = allowScale && last.height > 0 ? first.height / last.height : 1;
  const moved = Math.abs(dx) >= 0.5 || Math.abs(dy) >= 0.5;
  const scaled = allowScale && (Math.abs(sx - 1) >= 0.005 || Math.abs(sy - 1) >= 0.005);
  if (!moved && !scaled) return null;
  return { dx, dy, sx, sy, scale: scaled };
}

export function buildFlipTransformValue(delta: FlipTransform): string {
  const translate = `translate3d(${delta.dx.toFixed(2)}px, ${delta.dy.toFixed(2)}px, 0)`;
  return delta.scale ? `${translate} scale(${delta.sx.toFixed(4)}, ${delta.sy.toFixed(4)})` : translate;
}

function prefersReducedMotion(): boolean {
  return typeof window !== 'undefined'
    && typeof window.matchMedia === 'function'
    && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
}

function isNearViewport(rect: FlipRect, viewportHeight: number): boolean {
  return rect.width > 0
    && rect.height > 0
    && rect.top <= viewportHeight + 160
    && rect.top + rect.height >= -160;
}

function collectFlipTargets(root: ParentNode, viewportHeight: number): Array<{ el: HTMLElement; scale: boolean }> {
  const page = root.querySelector<HTMLElement>('.app-layout > main > .page.active');
  if (!page) return [];

  const result: Array<{ el: HTMLElement; scale: boolean }> = [];
  const seen = new Set<HTMLElement>();
  const add = (el: Element | null, scale: boolean) => {
    if (!(el instanceof HTMLElement) || seen.has(el)) return;
    seen.add(el);
    result.push({ el, scale });
  };

  for (const el of page.querySelectorAll('[data-sidebar-flip="position"]')) {
    add(el, false);
  }
  for (const group of page.querySelectorAll('[data-sidebar-flip="items"]')) {
    for (const child of group.children) {
      add(child, false);
    }
  }
  for (const group of page.querySelectorAll('[data-sidebar-flip="cards"]')) {
    for (const child of group.children) {
      if (!(child instanceof HTMLElement)) continue;
      const rect = child.getBoundingClientRect();
      if (isNearViewport(rect, viewportHeight)) {
        add(child, child.classList.contains('wallpaper-card') || child.classList.contains('wallpaper-skeleton'));
      }
    }
  }

  if (result.length === 0) {
    const first = page.firstElementChild;
    if (first instanceof HTMLElement) add(first, false);
  }
  return result;
}

export function captureSidebarFlip(): SidebarFlipSnapshot | null {
  if (typeof document === 'undefined' || typeof window === 'undefined') return null;
  if (prefersReducedMotion() || document.documentElement.classList.contains('app-booting')) {
    return null;
  }

  const viewportHeight = window.innerHeight || 900;
  const elements = collectFlipTargets(document, viewportHeight);
  if (!elements.length) return null;

  // Read live visual rects BEFORE cancelling any in-flight animations so rapid
  // mid-transition reversals start seamlessly from the exact current position.
  const targets: TrackedTarget[] = [];
  for (const { el, scale } of elements) {
    const r = el.getBoundingClientRect();
    if (r.width === 0 && r.height === 0) continue;
    targets.push({
      el,
      scale,
      rect: { left: r.left, top: r.top, width: r.width, height: r.height },
    });
  }

  for (const animation of activeAnimations) {
    animation.cancel();
  }
  activeAnimations.clear();

  return targets.length ? { targets } : null;
}

export function playSidebarFlip(snapshot: SidebarFlipSnapshot | null) {
  if (!snapshot || typeof window === 'undefined') return;
  if (prefersReducedMotion()) return;

  const viewportHeight = window.innerHeight || 900;
  const animations: Animation[] = [];

  // Read all final rects in one batch before starting animations to avoid read/write interleaving.
  const pending: Array<{ el: HTMLElement; delta: FlipTransform }> = [];
  for (const target of snapshot.targets) {
    if (!target.el.isConnected) continue;
    const r = target.el.getBoundingClientRect();
    if (r.width === 0 && r.height === 0) continue;
    if (target.scale && !isNearViewport(r, viewportHeight) && !isNearViewport(target.rect, viewportHeight)) {
      continue;
    }
    const delta = computeFlipTransform(target.rect, r, target.scale);
    if (delta) pending.push({ el: target.el, delta });
  }

  for (const { el, delta } of pending) {
    if (typeof el.animate !== 'function') continue;
    const fromTransform = buildFlipTransformValue(delta);
    const keyframes: Keyframe[] = delta.scale
      ? [
          { transformOrigin: '0 0', transform: fromTransform },
          { transformOrigin: '0 0', transform: 'none' },
        ]
      : [
          { transform: fromTransform },
          { transform: 'none' },
        ];
    const animation = el.animate(keyframes, {
      duration: SIDEBAR_MOTION_DURATION,
      easing: SIDEBAR_MOTION_EASING,
    });
    activeAnimations.add(animation);
    const cleanup = () => activeAnimations.delete(animation);
    animation.addEventListener('finish', cleanup, { once: true });
    animation.addEventListener('cancel', cleanup, { once: true });
    animations.push(animation);
  }
  return animations;
}
