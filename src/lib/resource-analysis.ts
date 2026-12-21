import { formatSize } from './format-size';

export interface KindSizeBucket {
  kind: string;
  count: number;
  bytes: number;
}

export interface FolderSizeBucket {
  folder: string;
  count: number;
  bytes: number;
}

export interface AnalysisEntryRef {
  index: number;
  path: string;
  kind: string;
  size: number;
}

export interface TextureResolutionInfo {
  index: number;
  path: string;
  size: number;
  width: number;
  height: number;
  textureWidth: number;
  textureHeight: number;
  format: string;
  isGif: boolean;
  isVideo: boolean;
  lz4?: boolean;
  mipmapCount: number;
  imageCount?: number;
  frameCount?: number;
  estimatedVramBytes?: number;
}

export type DependencyStatus = 'resolved' | 'builtin' | 'missing';

export interface AssetDependency {
  source: string;
  sourceIndex?: number | null;
  target: string;
  resolved: boolean;
  status?: DependencyStatus;
  targetIndex: number | null;
}

export interface PackageAnalysis {
  magic: string;
  totalEntries: number;
  totalBytes: number;
  totalVramBytes?: number;
  hasSceneJson: boolean;
  graphComplete?: boolean;
  sizeByKind: KindSizeBucket[];
  sizeByFolder?: FolderSizeBucket[];
  largestEntries: AnalysisEntryRef[];
  textures: TextureResolutionInfo[];
  dependencies: AssetDependency[];
  resolvedDeps?: number;
  builtinDeps?: number;
  missingDeps?: number;
  unusedEntries: AnalysisEntryRef[];
  unusedBytes: number;
}

export type TextureFormatGroup = 'all' | 'dxt' | 'rgba' | 'single' | 'gif' | 'video' | 'other';
export type TextureSortKey = 'pixels' | 'vram' | 'size' | 'path';
export type DependencyStatusFilter = 'all' | DependencyStatus;

export interface DependencyGroup {
  source: string;
  sourceIndex: number | null;
  edges: AssetDependency[];
  resolvedCount: number;
  builtinCount: number;
  missingCount: number;
}

export interface TextureBadges {
  resolutionTier: '4K' | '2K' | null;
  hasPadding: boolean;
  paddingWastePct: number;
  paddingWarning: boolean;
  uncompressedHeavy: boolean;
}

export const KIND_BAR_COLORS: Record<string, string> = {
  tex: '#d97757',
  video: '#7a8fc7',
  audio: '#78a67b',
  image: '#c79a52',
  text: '#9f82b8',
  other: '#8c867a',
};

export function kindBarColor(kind: string): string {
  return KIND_BAR_COLORS[kind] ?? KIND_BAR_COLORS.other;
}

export function sharePercent(part: number, total: number): string {
  if (!total || part <= 0) return '0%';
  const pct = (part / total) * 100;
  if (pct < 0.1) return '<0.1%';
  return `${pct.toFixed(1)}%`;
}

export function textureFormatGroup(tex: TextureResolutionInfo): Exclude<TextureFormatGroup, 'all'> {
  if (tex.isVideo || tex.format === 'MP4') return 'video';
  if (tex.isGif || tex.format === 'GIF') return 'gif';
  if (/^(DXT|ETC2)/i.test(tex.format)) return 'dxt';
  if (/^(R8|RG88)$/i.test(tex.format)) return 'single';
  if (/^(RGBA8888|RGB888|PNG|JPEG|BMP)$/i.test(tex.format)) return 'rgba';
  return 'other';
}

export function countTextureFormatGroups(textures: TextureResolutionInfo[]): Record<TextureFormatGroup, number> {
  const counts: Record<TextureFormatGroup, number> = {
    all: textures.length,
    dxt: 0,
    rgba: 0,
    single: 0,
    gif: 0,
    video: 0,
    other: 0,
  };
  for (const tex of textures) {
    counts[textureFormatGroup(tex)] += 1;
  }
  return counts;
}

export function textureVram(tex: TextureResolutionInfo): number {
  if (typeof tex.estimatedVramBytes === 'number' && tex.estimatedVramBytes >= 0) {
    return tex.estimatedVramBytes;
  }
  const tw = tex.textureWidth || tex.width;
  const th = tex.textureHeight || tex.height;
  return tw * th * 4;
}

export function textureBadges(tex: TextureResolutionInfo): TextureBadges {
  const maxDim = Math.max(tex.width, tex.height);
  const resolutionTier = maxDim >= 3840 ? '4K' : maxDim >= 2048 ? '2K' : null;
  const hasPadding = tex.textureWidth > 0 && tex.textureHeight > 0
    && (tex.textureWidth !== tex.width || tex.textureHeight !== tex.height);
  const imgPx = tex.width * tex.height;
  const texPx = tex.textureWidth * tex.textureHeight;
  const paddingWastePct = hasPadding && texPx > imgPx && texPx > 0
    ? Math.round((1 - imgPx / texPx) * 100)
    : 0;
  const paddingWarning = paddingWastePct >= 35 && texPx >= 256 * 256;
  const uncompressedHeavy = (tex.format === 'RGBA8888' || tex.format === 'RGB888')
    && !tex.isVideo && !tex.isGif && textureVram(tex) >= 8 * 1024 * 1024;
  return { resolutionTier, hasPadding, paddingWastePct, paddingWarning, uncompressedHeavy };
}

export function filterAndSortTextures(
  textures: TextureResolutionInfo[],
  options: { query?: string; formatGroup?: TextureFormatGroup; sortBy?: TextureSortKey } = {},
): TextureResolutionInfo[] {
  const term = (options.query ?? '').trim().toLowerCase();
  const group = options.formatGroup ?? 'all';
  const sortBy = options.sortBy ?? 'pixels';

  const list = textures.filter(tex => {
    if (group !== 'all' && textureFormatGroup(tex) !== group) return false;
    if (!term) return true;
    return tex.path.toLowerCase().includes(term)
      || tex.format.toLowerCase().includes(term)
      || `${tex.width}x${tex.height}`.includes(term);
  });

  return [...list].sort((a, b) => {
    if (sortBy === 'vram') {
      return textureVram(b) - textureVram(a) || b.size - a.size || a.path.localeCompare(b.path);
    }
    if (sortBy === 'size') {
      return b.size - a.size || textureVram(b) - textureVram(a) || a.path.localeCompare(b.path);
    }
    if (sortBy === 'path') {
      return a.path.localeCompare(b.path);
    }
    return (b.width * b.height) - (a.width * a.height) || b.size - a.size || a.path.localeCompare(b.path);
  });
}

export function dependencyStatus(edge: AssetDependency): DependencyStatus {
  if (edge.status === 'resolved' || edge.status === 'builtin' || edge.status === 'missing') {
    return edge.status;
  }
  return edge.resolved ? 'resolved' : 'missing';
}

export function countDependencyStatuses(deps: AssetDependency[]): Record<DependencyStatusFilter, number> {
  const counts: Record<DependencyStatusFilter, number> = {
    all: deps.length,
    resolved: 0,
    builtin: 0,
    missing: 0,
  };
  for (const edge of deps) {
    counts[dependencyStatus(edge)] += 1;
  }
  return counts;
}

export function filterDependencies(
  deps: AssetDependency[],
  options: { query?: string; status?: DependencyStatusFilter } = {},
): AssetDependency[] {
  const term = (options.query ?? '').trim().toLowerCase();
  const status = options.status ?? 'all';
  return deps.filter(edge => {
    if (status !== 'all' && dependencyStatus(edge) !== status) return false;
    if (!term) return true;
    return edge.source.toLowerCase().includes(term) || edge.target.toLowerCase().includes(term);
  });
}

export function groupDependenciesBySource(deps: AssetDependency[]): DependencyGroup[] {
  const map = new Map<string, DependencyGroup>();
  for (const edge of deps) {
    let group = map.get(edge.source);
    if (!group) {
      group = {
        source: edge.source,
        sourceIndex: edge.sourceIndex ?? null,
        edges: [],
        resolvedCount: 0,
        builtinCount: 0,
        missingCount: 0,
      };
      map.set(edge.source, group);
    }
    group.edges.push(edge);
    const st = dependencyStatus(edge);
    if (st === 'resolved') group.resolvedCount += 1;
    else if (st === 'builtin') group.builtinCount += 1;
    else group.missingCount += 1;
  }
  return [...map.values()];
}

export function filterUnusedEntries(entries: AnalysisEntryRef[], query = ''): AnalysisEntryRef[] {
  const term = query.trim().toLowerCase();
  if (!term) return entries;
  return entries.filter(e => e.path.toLowerCase().includes(term) || e.kind.toLowerCase().includes(term));
}

export function totalEstimatedVram(analysis: PackageAnalysis): number {
  if (typeof analysis.totalVramBytes === 'number') return analysis.totalVramBytes;
  return analysis.textures.reduce((sum, tex) => sum + textureVram(tex), 0);
}

export function formatAnalysisReportMarkdown(name: string, analysis: PackageAnalysis): string {
  const depCounts = countDependencyStatuses(analysis.dependencies);
  const vram = totalEstimatedVram(analysis);
  const lines: string[] = [
    `# ${name} — Package Analysis`,
    '',
    `- **Format**: \`${analysis.magic}\``,
    `- **Entries**: ${analysis.totalEntries} (${formatSize(analysis.totalBytes)})`,
    `- **Textures**: ${analysis.textures.length} (Est. VRAM: ${formatSize(vram)})`,
    `- **Dependencies**: ${depCounts.all} (In-package: ${depCounts.resolved}, Built-in: ${depCounts.builtin}, Missing: ${depCounts.missing})`,
    analysis.graphComplete === false ? "- **Unused Assets**: Unknown (incomplete graph)" : `- **Unused Assets**: ${analysis.unusedEntries.length} (${formatSize(analysis.unusedBytes)})`,
  ];

  if (analysis.sizeByKind.length) {
    lines.push('', '## Size by Type');
    for (const b of analysis.sizeByKind) {
      lines.push(`- ${b.kind}: ${b.count} files · ${formatSize(b.bytes)} (${sharePercent(b.bytes, analysis.totalBytes)})`);
    }
  }

  if (analysis.sizeByFolder?.length) {
    lines.push('', '## Size by Folder');
    for (const f of analysis.sizeByFolder.slice(0, 10)) {
      const label = f.folder ? `${f.folder}/` : '(root)';
      lines.push(`- \`${label}\`: ${f.count} files · ${formatSize(f.bytes)} (${sharePercent(f.bytes, analysis.totalBytes)})`);
    }
  }

  if (analysis.textures.length) {
    lines.push('', '## Top Textures');
    for (const tex of analysis.textures.slice(0, 10)) {
      lines.push(`- \`${tex.path}\` — ${tex.width}×${tex.height} · ${tex.format} · ${formatSize(tex.size)} (VRAM ${formatSize(textureVram(tex))})`);
    }
  }

  const missing = analysis.dependencies.filter(e => dependencyStatus(e) === 'missing');
  if (missing.length) {
    lines.push('', '## Missing References');
    for (const edge of missing.slice(0, 20)) {
      lines.push(`- \`${edge.source}\` → \`${edge.target}\``);
    }
  }

  if (analysis.unusedEntries.length) {
    lines.push('', '## Unused Assets');
    for (const entry of analysis.unusedEntries.slice(0, 20)) {
      lines.push(`- \`${entry.path}\` (${formatSize(entry.size)})`);
    }
  }

  return lines.join('\n');
}
