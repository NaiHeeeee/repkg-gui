export type InlineNote =
  | { kind: 'text' | 'bold' | 'code'; text: string }
  | { kind: 'link'; text: string; url: string };

export type NoteListItem = { content: InlineNote[]; children: InlineNote[][] };

export type NoteBlock =
  | { kind: 'heading'; level: number; content: InlineNote[] }
  | { kind: 'paragraph'; content: InlineNote[] }
  | { kind: 'list'; items: NoteListItem[] }
  | { kind: 'divider' };

function linkEnd(text: string, start: number): number {
  let depth = 0;
  for (let index = start; index < text.length && !/\s/.test(text[index]); index++) {
    if (text[index] === '(') depth++;
    if (text[index] === ')' && depth-- === 0) return index;
  }
  return -1;
}

function safeLink(target: string): string | null {
  if (!/^https:\/\/[^/\\]/i.test(target) || target.includes('\\')) return null;
  try {
    const url = new URL(target);
    return url.hostname && !url.username && !url.password ? url.href : null;
  } catch {
    return null;
  }
}

function parseInline(text: string): InlineNote[] {
  const tokens: InlineNote[] = [];
  const marker = /\*\*([^*\n]+)\*\*|`([^`\n]+)`|\[([^\]\n]+)\]\(/g;
  let offset = 0;
  for (let match = marker.exec(text); match; match = marker.exec(text)) {
    const end = match[3] ? linkEnd(text, marker.lastIndex) : -1;
    if (match[3] && end < 0) continue;
    if (match.index > offset) tokens.push({ kind: 'text', text: text.slice(offset, match.index) });
    if (match[3]) {
      const url = safeLink(text.slice(marker.lastIndex, end));
      tokens.push(url ? { kind: 'link', text: match[3], url } : { kind: 'text', text: match[3] });
      marker.lastIndex = end + 1;
    } else if (match[1]) {
      tokens.push({ kind: 'bold', text: match[1] });
    } else {
      tokens.push({ kind: 'code', text: match[2] });
    }
    offset = marker.lastIndex;
  }
  if (offset < text.length) tokens.push({ kind: 'text', text: text.slice(offset) });
  return tokens;
}

export function parseReleaseNotesMarkdown(markdown: string): NoteBlock[] {
  const blocks: NoteBlock[] = [];
  const paragraph: string[] = [];
  function flushParagraph() {
    if (paragraph.length) blocks.push({ kind: 'paragraph', content: parseInline(paragraph.join('\n')) });
    paragraph.length = 0;
  }
  for (const line of markdown.split(/\r\n|\r|\n/)) {
    const heading = /^(#{2,4})[ \t]+(.+)$/.exec(line);
    const listItem = /^([ \t]*)[-*][ \t]+(.+)$/.exec(line);
    if (heading || listItem || !line.trim() || line.trim() === '---') {
      flushParagraph();
      if (heading) {
        blocks.push({ kind: 'heading', level: heading[1].length, content: parseInline(heading[2].trim()) });
      } else if (listItem) {
        const content = parseInline(listItem[2].trim());
        let list = blocks.at(-1);
        if (list?.kind !== 'list') {
          list = { kind: 'list', items: [] };
          blocks.push(list);
        }
        const parent = list.items.at(-1);
        if (listItem[1] && parent) parent.children.push(content);
        else list.items.push({ content, children: [] });
      } else if (line.trim() === '---') {
        blocks.push({ kind: 'divider' });
      }
    } else {
      paragraph.push(line.trim());
    }
  }
  flushParagraph();
  return blocks;
}
