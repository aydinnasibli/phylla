// Highlights and search hits as backgrounds behind text: spans with a
// background wrapped around it. (The CSS Custom Highlight API would leave the
// page as it is, but WebKit draws no highlights over text that can't be
// selected, and the book's text can't be: the page selects it itself,
// selection.ts.) The highlight tool's drag is drawn the same way, in spans of
// its own inside the marks' (over them), so moving it redraws only itself.
//
// A mark can have a badge in the margin beside its last line. Badges are in a
// layer of their own over the text, never in it: a block's text is counted.

import type { PageMark } from './protocol';
import { charAtScreen, charBox, placeAt, rangeIn } from './text';

/** Where the view puts badges: the element they're in (positioned), and the text column a letter is in: its right edge and the margin after it. */
export interface BadgePlace {
  layer: HTMLElement;
  margin(x: number): { x: number; width: number };
}

let current: PageMark[] = [];
let stroke: PageMark[] = [];
let place: BadgePlace | null = null;

/** Take the spans of one layer (`data-mark` or `data-stroke`) off the text. */
function unwrap(layer: 'mark' | 'stroke') {
  for (const span of [...document.querySelectorAll(`span[data-${layer}]`)]) {
    const parent = span.parentNode!;
    while (span.firstChild) parent.insertBefore(span.firstChild, span);
    parent.removeChild(span);
    parent.normalize();
  }
}

/** Wrap the text of a range in spans with a background, node by node. */
function wrap(r: Range, m: PageMark, layer: 'mark' | 'stroke') {
  const walker = document.createTreeWalker(r.commonAncestorContainer, NodeFilter.SHOW_TEXT);
  const nodes: Text[] = [];
  for (let n = walker.nextNode() as Text | null; n; n = walker.nextNode() as Text | null) if (r.intersectsNode(n)) nodes.push(n);
  if (r.commonAncestorContainer instanceof Text) nodes.push(r.commonAncestorContainer);
  for (const n of nodes) {
    const s = n === r.startContainer ? r.startOffset : 0;
    const e = n === r.endContainer ? r.endOffset : n.data.length;
    if (e <= s) continue;
    const piece = s > 0 ? n.splitText(s) : n;
    if (e - s < piece.data.length) piece.splitText(e - s);
    const span = document.createElement('span');
    span.dataset[layer] = '1';
    span.style.backgroundColor = m.color;
    // A shadow, not a border: a border would lay the line out again.
    if (m.line) span.style.boxShadow = `inset 0 -2px 0 ${m.line}`;
    if (m.id) span.dataset.id = m.id;
    piece.parentNode!.insertBefore(span, piece);
    span.appendChild(piece);
  }
}

function wrapAll(marks: PageMark[], layer: 'mark' | 'stroke') {
  for (const m of marks) {
    const r = m.e > m.s ? rangeIn(document, m.b, m.s, m.e) : null;
    if (r) wrap(r, m, layer);
  }
}

/** Draw `marks` over the blocks on the page now. */
export function setMarks(marks: PageMark[]) {
  current = marks;
  draw();
}

/** The highlight tool's drag as it goes (none: it's over); the marks under it stay as they are. */
export function setStroke(marks: PageMark[]) {
  if (!marks.length && !stroke.length) return;
  stroke = marks;
  unwrap('stroke');
  wrapAll(stroke, 'stroke');
}

/** Draw the marks again (blocks were added to the page), the drag over them. */
export function draw() {
  unwrap('stroke');
  unwrap('mark');
  wrapAll(current, 'mark');
  wrapAll(stroke, 'stroke');
  placeBadges();
}

// ---- badges ----

const SIZE = 18;
/** A badge answers a touch this far (points) around it. */
const REACH = 10;
const NOTE = '<svg viewBox="0 0 12 12"><path d="M3 4h6M3 6.2h6M3 8.4h3.5"/></svg>';

/** The view the badges are drawn in (another one, when the mode changes). */
export function badgesIn(p: BadgePlace) {
  place = p;
}

/** Put the badges beside their marks (drawn, or the text under them moved). */
export function placeBadges() {
  for (const el of document.querySelectorAll('.badges')) el.remove();
  const marks = current.filter((m) => m.badge && m.e > m.s);
  if (!place || !marks.length) return;
  const origin = place.layer.getBoundingClientRect();
  const layer = document.createElement('div');
  layer.className = 'badges';
  const put: { x: number; y: number }[] = [];
  for (const m of marks) {
    const el = document.querySelector<HTMLElement>(`[data-b="${m.b}"]`);
    let box: DOMRect | null = null;
    for (let i = m.e - 1; el && !box && i >= m.s; i--) box = charBox(el, i);
    if (!box) continue;
    const { x: edge, width } = place.margin(box.left);
    const size = Math.max(12, Math.min(SIZE, width - 1));
    const x = edge + (width < size ? width - size : Math.min(8, (width - size) / 2)) - origin.left;
    let y = box.top + (box.height - size) / 2 - origin.top;
    // Two marks ending on one line, or on lines close together: one under the other.
    while (put.some((q) => Math.abs(q.x - x) < 1 && Math.abs(q.y - y) < size)) y += size + 2;
    put.push({ x, y });
    const b = document.createElement('i');
    b.className = 'badge';
    if (m.id) b.dataset.id = m.id;
    b.style.cssText = `left:${x}px;top:${y}px;width:${size}px;height:${size}px;font-size:${size * 0.6}px;background:${m.badge!.color};color:${m.badge!.ink}`;
    if (m.badge!.text) b.textContent = m.badge!.text;
    else b.innerHTML = NOTE;
    layer.appendChild(b);
  }
  // Last in the view: pages are kept in order before it.
  place.layer.appendChild(layer);
}

/** The ids of the marks at a point on screen (a badge's is its mark's), the one on top first. */
export function idsAt(x: number, y: number): string[] {
  const ids: string[] = [];
  let near = REACH;
  for (const b of document.querySelectorAll<HTMLElement>('.badge[data-id]')) {
    const r = b.getBoundingClientRect();
    const off = Math.max(r.left - x, x - r.right, r.top - y, y - r.bottom);
    if (off > near) continue;
    near = off;
    ids[0] = b.dataset.id!;
  }
  if (ids.length) return ids;
  const at = charAtScreen(x, y);
  if (!at) return ids;
  let span = placeAt(at.el, at.c).node.parentElement;
  for (; span && span !== at.el; span = span.parentElement) if (span.dataset.id && !ids.includes(span.dataset.id)) ids.push(span.dataset.id);
  return ids;
}
