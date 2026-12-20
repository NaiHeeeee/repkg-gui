export interface Rect {
  left: number;
  top: number;
  right: number;
  bottom: number;
  width: number;
}

export interface Bounds {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

export interface DropdownPlacement {
  left: number;
  top: number;
  minWidth: number;
  maxHeight: number;
  placement: 'bottom' | 'top';
}

export function intersectBounds(a: Bounds, b: Bounds): Bounds {
  const left = Math.max(a.left, b.left);
  const top = Math.max(a.top, b.top);
  const right = Math.max(left, Math.min(a.right, b.right));
  const bottom = Math.max(top, Math.min(a.bottom, b.bottom));
  return { left, top, right, bottom };
}

export function fitDropdownMenu(
  trigger: Rect,
  menuSize: { width: number; height: number },
  bounds: Bounds,
  origin: { left: number; top: number } = { left: 0, top: 0 },
  maxPreferredHeight = 360,
  gap = 4,
): DropdownPlacement {
  const availWidth = Math.max(0, bounds.right - bounds.left);
  const minWidth = Math.min(Math.max(0, Math.round(trigger.width)), availWidth);
  const width = Math.min(Math.max(menuSize.width, minWidth), availWidth);
  const targetLeft = Math.max(bounds.left, Math.min(trigger.right - width, bounds.right - width));

  const spaceBelow = Math.max(0, bounds.bottom - (trigger.bottom + gap));
  const spaceAbove = Math.max(0, trigger.top - gap - bounds.top);
  const placement: 'bottom' | 'top' =
    menuSize.height <= spaceBelow || spaceBelow >= spaceAbove ? 'bottom' : 'top';

  const space = placement === 'bottom' ? spaceBelow : spaceAbove;
  const maxHeight = Math.round(Math.max(0, Math.min(maxPreferredHeight, space)));
  const renderedHeight = Math.min(menuSize.height, maxHeight);
  const targetTop =
    placement === 'bottom'
      ? trigger.bottom + gap
      : Math.max(bounds.top, trigger.top - gap - renderedHeight);

  return {
    left: Math.round(targetLeft - origin.left),
    top: Math.round(targetTop - origin.top),
    minWidth: Math.round(minWidth),
    maxHeight,
    placement,
  };
}
