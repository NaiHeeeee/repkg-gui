export type ExtractionStage = 'extracting' | 'publishing';

export type ExtractionCardState =
  | {
      kind: 'running';
      jobId: string;
      fileIndex: number;
      totalFiles: number;
      fileName: string;
      currentEntry: number;
      totalEntries: number;
      entryPath: string;
      stage: ExtractionStage;
      percent: number | null;
      cancelling: boolean;
    }
  | {
      kind: 'done';
      tone: 'success' | 'warning' | 'error' | 'cancelled';
      summary: string;
      details: string;
      outputPath?: string;
      recoveryPath?: string;
    }
  | null;

export function computeOverallExtractionPercent(
  currentFileIndex: number,
  totalFiles: number,
  currentEntry: number,
  totalEntries: number,
): number | null {
  const files = Math.max(1, Math.floor(totalFiles));
  const completedFiles = Math.min(Math.max(Math.floor(currentFileIndex) - 1, 0), files);
  if (totalEntries > 0) {
    const entry = Math.min(Math.max(Math.floor(currentEntry), 0), totalEntries);
    const totalWork = BigInt(files) * BigInt(totalEntries);
    const completedWork = BigInt(completedFiles) * BigInt(totalEntries) + BigInt(entry);
    return Math.min(100, Math.max(0, Number((completedWork * 100n) / totalWork)));
  }
  if (completedFiles > 0) {
    return Math.min(100, Math.max(0, Math.floor((completedFiles * 100) / files)));
  }
  return null;
}

export function isExtractionCancelledError(error: unknown): boolean {
  const text = error instanceof Error ? error.message : String(error);
  return text.trim() === 'extract_cancelled' || text.includes('extract_cancelled');
}
