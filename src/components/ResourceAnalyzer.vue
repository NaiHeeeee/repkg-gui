<template>
  <div class="analyzer flex-1 min-h-0 flex flex-col gap-3 overflow-hidden text-sm">
    <!-- KPI Overview Strip -->
    <div class="grid grid-cols-2 lg:grid-cols-4 gap-2 shrink-0">
      <button type="button" class="analyzer-kpi text-left" :data-active="activeSection === 'sizes'" @click="activeSection = 'sizes'">
        <div class="flex items-center justify-between gap-2 text-[11px] text-[var(--text-secondary)]">
          <span>{{ t('analyze.kpi_package') }}</span>
          <span class="font-mono opacity-80">{{ analysis.magic }}</span>
        </div>
        <div class="mt-1 text-base font-semibold tabular-nums truncate">{{ formatSize(analysis.totalBytes) }}</div>
        <div class="mt-0.5 text-[11px] text-[var(--text-secondary)] tabular-nums truncate">
          {{ analysis.totalEntries }} {{ t('resources.files') }} · {{ folderBuckets.length }} {{ t('resources.folders') }}
        </div>
      </button>

      <button type="button" class="analyzer-kpi text-left" :data-active="activeSection === 'textures'" @click="activeSection = 'textures'">
        <div class="flex items-center justify-between gap-2 text-[11px] text-[var(--text-secondary)]">
          <span>{{ t('analyze.kpi_textures') }}</span>
          <span class="tabular-nums">{{ t('analyze.textures_count', { count: analysis.textures.length }) }}</span>
        </div>
        <div class="mt-1 text-base font-semibold tabular-nums truncate">{{ formatSize(vramTotal) }}</div>
        <div class="mt-0.5 text-[11px] text-[var(--text-secondary)] truncate">
          {{ t('analyze.est_vram') }}<template v-if="largestTexLabel"> · {{ largestTexLabel }}</template>
        </div>
      </button>

      <button type="button" class="analyzer-kpi text-left" :data-active="activeSection === 'deps'" @click="activeSection = 'deps'">
        <div class="flex items-center justify-between gap-2 text-[11px] text-[var(--text-secondary)]">
          <span>{{ t('analyze.kpi_deps') }}</span>
          <span v-if="depCounts.missing > 0" class="pill pill-missing">{{ t('analyze.missing_count', { count: depCounts.missing }) }}</span>
        </div>
        <div class="mt-1 text-base font-semibold tabular-nums truncate">{{ depCounts.all }}</div>
        <div class="mt-0.5 text-[11px] text-[var(--text-secondary)] tabular-nums truncate">
          {{ t('analyze.dep_summary_counts', { resolved: depCounts.resolved, builtin: depCounts.builtin }) }}
        </div>
      </button>

      <button type="button" class="analyzer-kpi text-left" :data-active="activeSection === 'unused'" @click="activeSection = 'unused'">
        <div class="flex items-center justify-between gap-2 text-[11px] text-[var(--text-secondary)]">
          <span>{{ t('analyze.kpi_unused') }}</span>
          <span v-if="analysis.unusedEntries.length" class="pill pill-warn">{{ t('analyze.unused_count', { count: analysis.unusedEntries.length }) }}</span>
        </div>
        <div class="mt-1 text-base font-semibold tabular-nums truncate"
          :class="analysis.unusedEntries.length ? 'text-[var(--warning-text)]' : ''">
          {{ analysis.graphComplete === false ? '—' : analysis.unusedEntries.length ? formatSize(analysis.unusedBytes) : t('analyze.unused_count', { count: 0 }) }}
        </div>
        <div class="mt-0.5 text-[11px] text-[var(--text-secondary)] truncate">
          <template v-if="!analysis.hasSceneJson">{{ t('analyze.no_scene_root') }}</template>
          <template v-else-if="analysis.graphComplete === false">{{ t('analyze.incomplete_graph') }}</template>
          <template v-else-if="analysis.unusedEntries.length">
            {{ t('analyze.reclaimable', { pct: sharePercent(analysis.unusedBytes, analysis.totalBytes) }) }}
          </template>
          <template v-else>{{ t('analyze.all_used') }}</template>
        </div>
      </button>
    </div>

    <!-- Section Tabs + Copy Action -->
    <div class="flex flex-wrap items-center gap-2 shrink-0">
      <button v-for="section in sections" :key="section.id" type="button"
        class="sort-btn h-8 px-3 glass-effect rounded-md text-xs inline-flex items-center gap-1.5"
        :aria-pressed="activeSection === section.id" @click="activeSection = section.id">
        <span>{{ section.label }}</span>
        <small v-if="section.count !== undefined" class="tabular-nums opacity-80">{{ section.count }}</small>
      </button>
      <button type="button"
        class="ml-auto h-8 px-3 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-xs inline-flex items-center gap-1.5"
        @click="copyReport">
        <svg class="w-3.5 h-3.5 shrink-0" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <rect x="9" y="9" width="13" height="13" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/>
        </svg>
        <span>{{ copied ? t('analyze.report_copied') : t('analyze.copy_report') }}</span>
      </button>
    </div>

    <!-- SECTION 1: Sizes -->
    <template v-if="activeSection === 'sizes'">
      <div class="flex-1 min-h-0 overflow-auto space-y-3 pr-1">
        <div class="grid grid-cols-1 gap-3" :class="folderBuckets.length ? 'lg:grid-cols-2' : ''">
          <!-- By Type -->
          <section class="analyzer-card p-3 space-y-2.5">
            <div class="flex items-center justify-between gap-2">
              <h4 class="text-xs font-semibold text-[var(--text-secondary)]">{{ t('analyze.size_distribution') }}</h4>
              <span class="text-[11px] text-[var(--text-secondary)] tabular-nums">{{ formatSize(analysis.totalBytes) }}</span>
            </div>
            <!-- Multi-segment stacked bar -->
            <div class="h-2.5 rounded-full bg-[var(--bg-tertiary)] overflow-hidden flex gap-px" role="presentation">
              <div v-for="bucket in analysis.sizeByKind" :key="bucket.kind"
                class="h-full first:rounded-l-full last:rounded-r-full transition-all"
                :title="`${kindLabel(bucket.kind)} · ${formatSize(bucket.bytes)} (${sharePercent(bucket.bytes, analysis.totalBytes)})`"
                :style="{
                  width: analysis.totalBytes ? Math.max(1.5, bucket.bytes / analysis.totalBytes * 100) + '%' : '0%',
                  background: kindBarColor(bucket.kind)
                }" />
            </div>
            <div class="space-y-1.5 pt-0.5">
              <div v-for="bucket in analysis.sizeByKind" :key="bucket.kind"
                class="grid grid-cols-[auto_minmax(0,1fr)_auto] items-center gap-2 text-xs">
                <span class="w-2.5 h-2.5 rounded-full shrink-0" :style="{ background: kindBarColor(bucket.kind) }" />
                <span class="truncate font-medium">
                  {{ kindLabel(bucket.kind) }}
                  <span class="text-[var(--text-secondary)] font-normal tabular-nums">· {{ bucket.count }}</span>
                </span>
                <span class="tabular-nums text-[var(--text-secondary)] text-right">
                  {{ formatSize(bucket.bytes) }}
                  <span class="inline-block w-12 text-right opacity-80">{{ sharePercent(bucket.bytes, analysis.totalBytes) }}</span>
                </span>
              </div>
            </div>
          </section>

          <!-- By Folder -->
          <section v-if="folderBuckets.length" class="analyzer-card p-3 space-y-2.5">
            <div class="flex items-center justify-between gap-2">
              <h4 class="text-xs font-semibold text-[var(--text-secondary)]">{{ t('analyze.folder_distribution') }}</h4>
              <span class="text-[11px] text-[var(--text-secondary)] tabular-nums">{{ folderBuckets.length }} {{ t('resources.folders') }}</span>
            </div>
            <div class="space-y-2">
              <div v-for="bucket in folderBuckets" :key="bucket.folder || '__root__'" class="space-y-1">
                <div class="flex items-center justify-between gap-2 text-xs">
                  <span class="truncate font-medium font-mono">
                    {{ bucket.folder ? bucket.folder + '/' : t('analyze.root_folder') }}
                    <span class="font-sans text-[var(--text-secondary)] font-normal tabular-nums">· {{ bucket.count }}</span>
                  </span>
                  <span class="shrink-0 tabular-nums text-[var(--text-secondary)]">
                    {{ formatSize(bucket.bytes) }}
                    <span class="inline-block w-12 text-right opacity-80">{{ sharePercent(bucket.bytes, analysis.totalBytes) }}</span>
                  </span>
                </div>
                <div class="h-1.5 rounded-full bg-[var(--bg-tertiary)] overflow-hidden">
                  <div class="h-full rounded-full bg-[var(--accent-color)]"
                    :style="{ width: analysis.totalBytes ? Math.max(2, bucket.bytes / analysis.totalBytes * 100) + '%' : '0%' }" />
                </div>
              </div>
            </div>
          </section>
        </div>

        <!-- Largest Files -->
        <section class="analyzer-card overflow-clip">
          <div class="analyzer-thead largest-grid px-3 py-2 text-[11px] font-semibold text-[var(--text-secondary)]">
            <span>#</span>
            <span>{{ t('analyze.format') }}</span>
            <span>{{ t('analyze.largest_files') }}</span>
            <span class="text-right">{{ t('analyze.sizes') }}</span>
            <span class="text-right">{{ t('analyze.file_size') }}</span>
          </div>
          <div class="divide-y divide-[var(--border-subtle)]">
            <button v-for="(item, idx) in analysis.largestEntries" :key="item.index" type="button"
              class="btn-row largest-grid w-full px-3 py-2 text-left text-xs hover:bg-[var(--bg-tertiary)] transition-colors"
              :title="item.path" @click="emit('select', item.index)">
              <span class="tabular-nums text-[var(--text-secondary)]">{{ idx + 1 }}</span>
              <span>
                <span class="pill pill-muted">{{ kindLabel(item.kind) }}</span>
              </span>
              <span class="truncate font-mono text-[var(--text-primary)]">{{ item.path }}</span>
              <span class="flex items-center justify-end gap-2">
                <span class="hidden sm:inline-block w-12 h-1.5 rounded-full bg-[var(--bg-tertiary)] overflow-hidden">
                  <span class="block h-full rounded-full"
                    :style="{ width: analysis.totalBytes ? Math.max(4, item.size / analysis.totalBytes * 100) + '%' : '0%', background: kindBarColor(item.kind) }" />
                </span>
                <span class="tabular-nums text-[var(--text-secondary)] w-10 text-right">{{ sharePercent(item.size, analysis.totalBytes) }}</span>
              </span>
              <span class="tabular-nums text-right text-[var(--text-secondary)]">{{ formatSize(item.size) }}</span>
            </button>
          </div>
        </section>
      </div>
    </template>

    <!-- SECTION 2: Textures -->
    <template v-else-if="activeSection === 'textures'">
      <div v-if="analysis.textures.length" class="flex flex-wrap items-center gap-2 shrink-0">
        <label class="relative flex items-center grow min-w-[180px]">
          <svg class="absolute left-2.5 z-10 pointer-events-none text-[var(--text-secondary)]" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/>
          </svg>
          <input v-model="texQuery" type="search"
            class="block h-8 w-full min-w-0 pl-9 pr-2.5 glass-effect rounded-md text-xs focus:outline-none focus:ring-2 focus:ring-[var(--accent-fg)]"
            :placeholder="t('analyze.search_textures')" :aria-label="t('analyze.search_textures')">
        </label>
        <div class="flex flex-wrap items-center gap-1">
          <button v-for="fg in texFormatChips" :key="fg.id" type="button"
            class="sort-btn h-8 px-2.5 glass-effect rounded-md text-xs inline-flex items-center gap-1"
            :aria-pressed="texFormat === fg.id" @click="texFormat = fg.id">
            <span>{{ fg.label }}</span>
            <small class="tabular-nums opacity-75">{{ fg.count }}</small>
          </button>
        </div>
        <div class="flex items-center gap-1 ml-auto">
          <button v-for="opt in texSortOptions" :key="opt.id" type="button"
            class="sort-btn h-8 px-2.5 glass-effect rounded-md text-xs"
            :aria-pressed="texSort === opt.id" @click="texSort = opt.id">
            {{ opt.label }}
          </button>
        </div>
      </div>

      <div class="flex-1 min-h-0 overflow-auto pr-1">
        <p v-if="!analysis.textures.length" class="analyzer-card p-6 text-center text-[var(--text-secondary)]">{{ t('resources.empty') }}</p>
        <p v-else-if="!filteredTextures.length" class="analyzer-card p-6 text-center text-[var(--text-secondary)]">{{ t('analyze.no_matches') }}</p>
        <div v-else class="analyzer-card overflow-clip">
          <div class="analyzer-thead tex-grid px-3 py-2 text-[11px] font-semibold text-[var(--text-secondary)]">
            <span>{{ t('analyze.path') }}</span>
            <span>{{ t('analyze.resolution') }}</span>
            <span>{{ t('analyze.format') }}</span>
            <span class="text-right">{{ t('analyze.vram_short') }}</span>
            <span class="text-right">{{ t('analyze.file_size') }}</span>
          </div>
          <div class="divide-y divide-[var(--border-subtle)]">
            <button v-for="item in filteredTextures" :key="item.tex.index" type="button"
              class="btn-row tex-grid w-full px-3 py-2 text-left text-xs hover:bg-[var(--bg-tertiary)] transition-colors"
              :title="item.tex.path" @click="emit('select', item.tex.index)">
              <span class="min-w-0 flex items-center gap-1.5">
                <span class="truncate font-mono text-[var(--text-primary)]">{{ item.tex.path }}</span>
                <span v-if="item.badges.paddingWarning" class="pill pill-warn shrink-0">
                  {{ t('analyze.padding_waste', { pct: item.badges.paddingWastePct }) }}
                </span>
                <span v-if="item.badges.uncompressedHeavy" class="pill pill-warn shrink-0">
                  {{ t('analyze.uncompressed_hint') }}
                </span>
              </span>
              <span class="tabular-nums text-[var(--text-primary)] flex items-center gap-1.5 flex-wrap">
                <span>{{ item.tex.width }}×{{ item.tex.height }}</span>
                <span v-if="item.badges.resolutionTier" class="pill pill-accent">{{ item.badges.resolutionTier }}</span>
                <span v-if="item.badges.hasPadding" class="text-[11px] text-[var(--text-secondary)]">({{ item.tex.textureWidth }}×{{ item.tex.textureHeight }})</span>
              </span>
              <span class="flex items-center gap-1 flex-wrap">
                <span class="pill pill-muted font-mono">{{ item.tex.format }}</span>
                <span v-if="item.tex.lz4" class="pill pill-muted">LZ4</span>
                <span v-if="item.tex.isGif && (item.tex.frameCount ?? 0) > 1" class="pill pill-muted">
                  {{ t('analyze.frames_count', { count: item.tex.frameCount ?? 0 }) }}
                </span>
              </span>
              <span class="tabular-nums text-right text-[var(--text-secondary)]">{{ formatSize(textureVram(item.tex)) }}</span>
              <span class="tabular-nums text-right text-[var(--text-secondary)]">{{ formatSize(item.tex.size) }}</span>
            </button>
          </div>
        </div>
      </div>
    </template>

    <!-- SECTION 3: Dependencies -->
    <template v-else-if="activeSection === 'deps'">
      <div v-if="analysis.dependencies.length" class="flex flex-wrap items-center gap-2 shrink-0">
        <label class="relative flex items-center grow min-w-[180px]">
          <svg class="absolute left-2.5 z-10 pointer-events-none text-[var(--text-secondary)]" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/>
          </svg>
          <input v-model="depQuery" type="search"
            class="block h-8 w-full min-w-0 pl-9 pr-2.5 glass-effect rounded-md text-xs focus:outline-none focus:ring-2 focus:ring-[var(--accent-fg)]"
            :placeholder="t('analyze.search_deps')" :aria-label="t('analyze.search_deps')">
        </label>

        <div class="flex flex-wrap items-center gap-1">
          <button v-for="st in depStatusChips" :key="st.id" type="button"
            class="sort-btn h-8 px-2.5 glass-effect rounded-md text-xs inline-flex items-center gap-1"
            :class="st.id === 'missing' && st.count > 0 && depStatus !== 'missing' ? 'text-[var(--danger-text)]' : ''"
            :aria-pressed="depStatus === st.id"
            :disabled="st.id !== 'all' && st.count === 0 && depStatus !== st.id"
            @click="depStatus = st.id">
            <span>{{ st.label }}</span>
            <small class="tabular-nums opacity-80">{{ st.count }}</small>
          </button>
        </div>

        <div class="flex items-center gap-1 ml-auto">
          <button type="button" class="sort-btn h-8 px-2.5 glass-effect rounded-md text-xs"
            :aria-pressed="depView === 'grouped'" @click="depView = 'grouped'">
            {{ t('analyze.view_grouped') }}
          </button>
          <button type="button" class="sort-btn h-8 px-2.5 glass-effect rounded-md text-xs"
            :aria-pressed="depView === 'flat'" @click="depView = 'flat'">
            {{ t('analyze.view_flat') }}
          </button>
          <button v-if="depView === 'grouped' && depGroups.length > 1 && !autoExpandAllDeps" type="button"
            class="h-8 px-2.5 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-xs"
            @click="toggleAllGroups">
            {{ allGroupsExpanded ? t('analyze.collapse_all') : t('analyze.expand_all') }}
          </button>
        </div>
      </div>

      <div class="flex-1 min-h-0 overflow-auto pr-1">
        <p v-if="!analysis.dependencies.length" class="analyzer-card p-6 text-center text-[var(--text-secondary)]">
          {{ t('analyze.no_dependencies') }}
        </p>
        <p v-else-if="!filteredDeps.length" class="analyzer-card p-6 text-center text-[var(--text-secondary)]">
          {{ t('analyze.no_matches') }}
        </p>

        <!-- Grouped by Source View -->
        <div v-else-if="depView === 'grouped'" class="space-y-2">
          <section v-for="group in depGroups" :key="group.source" class="analyzer-card overflow-clip">
            <div class="dep-group-header flex items-center gap-2 px-3 py-2 text-xs">
              <button type="button"
                class="w-6 h-6 grid place-items-center rounded hover:bg-[var(--bg-tertiary)] text-[var(--text-secondary)] shrink-0"
                :aria-expanded="isGroupExpanded(group.source)"
                :aria-label="group.source"
                @click="toggleGroup(group.source)">
                <svg class="w-3.5 h-3.5 transition-transform" :class="isGroupExpanded(group.source) ? 'rotate-90' : ''"
                  viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path d="m9 6 6 6-6 6"/>
                </svg>
              </button>
              <button v-if="group.sourceIndex !== null" type="button"
                class="btn-link font-mono font-medium truncate text-left text-[var(--text-primary)] hover:text-[var(--accent-fg)] hover:underline"
                :title="group.source" @click="emit('select', group.sourceIndex)">
                {{ group.source }}
              </button>
              <span v-else class="font-mono font-medium truncate text-[var(--text-primary)]" :title="group.source">
                {{ group.source }}
              </span>
              <div class="ml-auto flex items-center gap-1.5 shrink-0">
                <span v-if="group.missingCount > 0" class="pill pill-missing tabular-nums">
                  {{ t('analyze.status_missing') }} {{ group.missingCount }}
                </span>
                <span v-if="group.builtinCount > 0" class="pill pill-builtin tabular-nums">
                  {{ t('analyze.status_builtin') }} {{ group.builtinCount }}
                </span>
                <span class="pill pill-muted tabular-nums">{{ group.edges.length }}</span>
              </div>
            </div>

            <div v-if="isGroupExpanded(group.source)" class="divide-y divide-[var(--border-subtle)] border-t border-[var(--border-subtle)]">
              <div v-for="(edge, idx) in group.edges" :key="idx" class="dep-group-row px-3 py-1.5 text-xs hover:bg-[var(--bg-tertiary)]/55">
                <span class="text-center text-[var(--text-muted)] select-none" aria-hidden="true">→</span>
                <button v-if="edge.targetIndex !== null" type="button"
                  class="btn-link font-mono truncate text-left text-[var(--accent-fg)] hover:underline"
                  :title="edge.target" @click="emit('select', edge.targetIndex)">
                  {{ edge.target }}
                </button>
                <span v-else class="font-mono truncate"
                  :class="dependencyStatus(edge) === 'missing' ? 'text-[var(--danger-text)]' : 'text-[var(--text-secondary)]'"
                  :title="edge.target">
                  {{ edge.target }}
                </span>
                <span class="pill" :class="statusPillClass(edge)">{{ statusLabel(edge) }}</span>
              </div>
            </div>
          </section>
        </div>

        <!-- Flat Aligned Table View (Fixed 4-column grid keeps → strictly aligned) -->
        <div v-else class="analyzer-card overflow-clip">
          <div class="analyzer-thead dep-flat-grid px-3 py-2 text-[11px] font-semibold text-[var(--text-secondary)]">
            <span>{{ t('analyze.source') }}</span>
            <span class="text-center opacity-60" aria-hidden="true">→</span>
            <span>{{ t('analyze.target') }}</span>
            <span class="text-right">{{ t('analyze.status') }}</span>
          </div>
          <div class="divide-y divide-[var(--border-subtle)]">
            <div v-for="(edge, idx) in filteredDeps" :key="idx"
              class="dep-flat-grid px-3 py-2 text-xs hover:bg-[var(--bg-tertiary)]/55">
              <button v-if="edge.sourceIndex !== null && edge.sourceIndex !== undefined" type="button"
                class="btn-link font-mono truncate text-left text-[var(--text-secondary)] hover:text-[var(--text-primary)] hover:underline"
                :title="edge.source" @click="emit('select', edge.sourceIndex)">
                {{ edge.source }}
              </button>
              <span v-else class="font-mono truncate text-[var(--text-secondary)]" :title="edge.source">
                {{ edge.source }}
              </span>
              <span class="text-center text-[var(--text-muted)] select-none" aria-hidden="true">→</span>
              <button v-if="edge.targetIndex !== null" type="button"
                class="btn-link font-mono truncate text-left text-[var(--accent-fg)] hover:underline"
                :title="edge.target" @click="emit('select', edge.targetIndex)">
                {{ edge.target }}
              </button>
              <span v-else class="font-mono truncate"
                :class="dependencyStatus(edge) === 'missing' ? 'text-[var(--danger-text)]' : 'text-[var(--text-secondary)]'"
                :title="edge.target">
                {{ edge.target }}
              </span>
              <span class="flex justify-end">
                <span class="pill" :class="statusPillClass(edge)">{{ statusLabel(edge) }}</span>
              </span>
            </div>
          </div>
        </div>
      </div>
    </template>

    <!-- SECTION 4: Unused Assets -->
    <template v-else>
      <div v-if="analysis.hasSceneJson && analysis.unusedEntries.length" class="flex flex-wrap items-center gap-2 shrink-0">
        <div class="analyzer-card flex items-center gap-3 px-3 py-2 grow min-w-[220px]">
          <span class="text-xs font-medium text-[var(--warning-text)]">
            {{ t('analyze.unused_summary', { count: analysis.unusedEntries.length, size: formatSize(analysis.unusedBytes) }) }}
            <span class="text-[var(--text-secondary)] font-normal">
              · {{ t('analyze.reclaimable', { pct: sharePercent(analysis.unusedBytes, analysis.totalBytes) }) }}
            </span>
          </span>
          <button type="button"
            class="ml-auto h-7 px-2.5 glass-effect hover:bg-[var(--bg-tertiary)] rounded-md text-xs text-[var(--accent-fg)] shrink-0"
            @click="emit('selectUnused', analysis.unusedEntries.map(e => e.index))">
            {{ t('analyze.select_unused') }}
          </button>
        </div>
        <label class="relative flex items-center min-w-[180px]">
          <svg class="absolute left-2.5 z-10 pointer-events-none text-[var(--text-secondary)]" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <circle cx="10" cy="10" r="7"/><path d="m15 15 6 6"/>
          </svg>
          <input v-model="unusedQuery" type="search"
            class="block h-8 w-full min-w-0 pl-9 pr-2.5 glass-effect rounded-md text-xs focus:outline-none focus:ring-2 focus:ring-[var(--accent-fg)]"
            :placeholder="t('analyze.search_unused')" :aria-label="t('analyze.search_unused')">
        </label>
      </div>

      <div class="flex-1 min-h-0 overflow-auto pr-1">
        <p v-if="!analysis.hasSceneJson" class="analyzer-card p-6 text-center text-[var(--text-secondary)]">
          {{ t('analyze.no_scene_root') }}
        </p>
        <p v-else-if="analysis.graphComplete === false" class="analyzer-card p-6 text-center text-[var(--text-secondary)]">{{ t('analyze.incomplete_graph') }}</p>
        <p v-else-if="!analysis.unusedEntries.length" class="analyzer-card p-6 text-center text-[var(--text-secondary)]">
          {{ t('analyze.no_unused') }}
        </p>
        <p v-else-if="!filteredUnused.length" class="analyzer-card p-6 text-center text-[var(--text-secondary)]">
          {{ t('analyze.no_matches') }}
        </p>
        <div v-else class="analyzer-card overflow-clip">
          <div class="analyzer-thead unused-grid px-3 py-2 text-[11px] font-semibold text-[var(--text-secondary)]">
            <span>{{ t('analyze.format') }}</span>
            <span>{{ t('analyze.path') }}</span>
            <span class="text-right">{{ t('analyze.sizes') }}</span>
            <span class="text-right">{{ t('analyze.file_size') }}</span>
          </div>
          <div class="divide-y divide-[var(--border-subtle)]">
            <button v-for="item in filteredUnused" :key="item.index" type="button"
              class="btn-row unused-grid w-full px-3 py-2 text-left text-xs hover:bg-[var(--bg-tertiary)] transition-colors"
              :title="item.path" @click="emit('select', item.index)">
              <span><span class="pill pill-muted">{{ kindLabel(item.kind) }}</span></span>
              <span class="truncate font-mono text-[var(--text-primary)]">{{ item.path }}</span>
              <span class="tabular-nums text-right text-[var(--text-secondary)]">{{ sharePercent(item.size, analysis.totalBytes) }}</span>
              <span class="tabular-nums text-right text-[var(--text-secondary)]">{{ formatSize(item.size) }}</span>
            </button>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { t, type TranslationKey } from '../i18n';
import { formatSize } from '../lib/format-size';
import { notify } from '../lib/notifications';
import {
  countDependencyStatuses,
  countTextureFormatGroups,
  dependencyStatus,
  filterAndSortTextures,
  filterDependencies,
  filterUnusedEntries,
  formatAnalysisReportMarkdown,
  groupDependenciesBySource,
  kindBarColor,
  sharePercent,
  textureBadges,
  textureVram,
  totalEstimatedVram,
  type AssetDependency,
  type DependencyStatusFilter,
  type PackageAnalysis,
  type TextureFormatGroup,
  type TextureSortKey,
} from '../lib/resource-analysis';

export type { PackageAnalysis };

const props = defineProps<{ analysis: PackageAnalysis; sourceName?: string }>();
const emit = defineEmits<{ select: [index: number]; selectUnused: [indices: number[]] }>();

const activeSection = ref<'sizes' | 'textures' | 'deps' | 'unused'>('sizes');
const texQuery = ref('');
const texFormat = ref<TextureFormatGroup>('all');
const texSort = ref<TextureSortKey>('pixels');
const depQuery = ref('');
const depStatus = ref<DependencyStatusFilter>('all');
const depView = ref<'grouped' | 'flat'>('grouped');
const unusedQuery = ref('');
const expandedSources = ref(new Set<string>());
const copied = ref(false);
let copyTimer: number | undefined;

const sections = computed(() => [
  { id: 'sizes' as const, label: t('analyze.sizes') },
  { id: 'textures' as const, label: t('analyze.textures'), count: props.analysis.textures.length },
  { id: 'deps' as const, label: t('analyze.dependencies'), count: props.analysis.dependencies.length },
  { id: 'unused' as const, label: t('analyze.unused'), count: props.analysis.unusedEntries.length },
]);

const vramTotal = computed(() => totalEstimatedVram(props.analysis));
const largestTexLabel = computed(() => {
  const top = props.analysis.textures[0];
  return top ? `${top.width}×${top.height}` : '';
});

const folderBuckets = computed(() => {
  if (props.analysis.sizeByFolder?.length) return props.analysis.sizeByFolder;
  return [];
});

const texFormatCounts = computed(() => countTextureFormatGroups(props.analysis.textures));
const texFormatChips = computed(() => {
  const counts = texFormatCounts.value;
  const defs: { id: TextureFormatGroup; label: string }[] = [
    { id: 'all', label: t('analyze.status_all') },
    { id: 'dxt', label: 'DXT/ETC2' },
    { id: 'rgba', label: 'RGBA/RGB' },
    { id: 'single', label: 'R8/RG88' },
    { id: 'gif', label: 'GIF' },
    { id: 'video', label: 'MP4' },
    { id: 'other', label: t('resources.other') },
  ];
  return defs
    .filter(d => d.id === 'all' || counts[d.id] > 0 || texFormat.value === d.id)
    .map(d => ({ ...d, count: counts[d.id] }));
});

const texSortOptions = computed<{ id: TextureSortKey; label: string }[]>(() => [
  { id: 'pixels', label: t('analyze.sort_pixels') },
  { id: 'vram', label: t('analyze.sort_vram') },
  { id: 'size', label: t('analyze.sort_size') },
  { id: 'path', label: t('analyze.sort_path') },
]);

const filteredTextures = computed(() =>
  filterAndSortTextures(props.analysis.textures, {
    query: texQuery.value,
    formatGroup: texFormat.value,
    sortBy: texSort.value,
  }).map(tex => ({ tex, badges: textureBadges(tex) })),
);

const depCounts = computed(() => countDependencyStatuses(props.analysis.dependencies));
const depStatusChips = computed(() => [
  { id: 'all' as const, label: t('analyze.status_all'), count: depCounts.value.all },
  { id: 'resolved' as const, label: t('analyze.status_resolved'), count: depCounts.value.resolved },
  { id: 'builtin' as const, label: t('analyze.status_builtin'), count: depCounts.value.builtin },
  { id: 'missing' as const, label: t('analyze.status_missing'), count: depCounts.value.missing },
]);

const filteredDeps = computed(() =>
  filterDependencies(props.analysis.dependencies, {
    query: depQuery.value,
    status: depStatus.value,
  }),
);
const depGroups = computed(() => groupDependenciesBySource(filteredDeps.value));
const autoExpandAllDeps = computed(() => depQuery.value.trim().length > 0 || depStatus.value !== 'all');
const allGroupsExpanded = computed(() =>
  depGroups.value.length > 0 && depGroups.value.every(g => expandedSources.value.has(g.source)),
);

watch(() => props.analysis, (next) => {
  const groups = groupDependenciesBySource(next.dependencies);
  const initial = new Set<string>();
  const count = groups.length <= 6 ? groups.length : 3;
  for (let i = 0; i < count; i++) {
    initial.add(groups[i].source);
  }
  expandedSources.value = initial;
}, { immediate: true });

function isGroupExpanded(source: string) {
  return autoExpandAllDeps.value || expandedSources.value.has(source);
}

function toggleGroup(source: string) {
  const next = new Set(expandedSources.value);
  if (next.has(source)) next.delete(source);
  else next.add(source);
  expandedSources.value = next;
}

function toggleAllGroups() {
  if (allGroupsExpanded.value) {
    expandedSources.value = new Set();
  } else {
    expandedSources.value = new Set(depGroups.value.map(g => g.source));
  }
}

const filteredUnused = computed(() => filterUnusedEntries(props.analysis.unusedEntries, unusedQuery.value));

function kindLabel(kind: string) {
  return t(('resources.' + kind) as TranslationKey);
}

function statusLabel(edge: AssetDependency) {
  const st = dependencyStatus(edge);
  if (st === 'resolved') return t('analyze.status_resolved');
  if (st === 'builtin') return t('analyze.status_builtin');
  return t('analyze.status_missing');
}

function statusPillClass(edge: AssetDependency) {
  const st = dependencyStatus(edge);
  if (st === 'resolved') return 'pill-resolved';
  if (st === 'builtin') return 'pill-builtin';
  return 'pill-missing';
}

async function copyReport() {
  const markdown = formatAnalysisReportMarkdown(props.sourceName || props.analysis.magic, props.analysis);
  try {
    await navigator.clipboard.writeText(markdown);
    copied.value = true;
    window.clearTimeout(copyTimer);
    copyTimer = window.setTimeout(() => { copied.value = false; }, 1800);
  } catch {
    void notify(t('analyze.report_copy_failed'));
  }
}
</script>

<style scoped>
.analyzer-card {
  border-radius: 12px;
  border: 1px solid var(--border-color);
  background: color-mix(in srgb, var(--bg-tertiary) 42%, transparent);
}

.analyzer-kpi {
  border-radius: 12px;
  border: 1px solid var(--border-color);
  background: color-mix(in srgb, var(--bg-tertiary) 46%, transparent);
  padding: 10px 12px;
  transition: border-color var(--motion-interaction) var(--motion-ease),
              background-color var(--motion-interaction) var(--motion-ease);
}

.analyzer-kpi:hover {
  background: color-mix(in srgb, var(--bg-tertiary) 72%, transparent);
}

.analyzer-kpi[data-active='true'] {
  border-color: color-mix(in srgb, var(--accent-color) 65%, var(--border-color));
  background: color-mix(in srgb, var(--accent-wash) 70%, var(--bg-tertiary));
}

.analyzer-thead {
  position: sticky;
  top: 0;
  z-index: 2;
  background: color-mix(in srgb, var(--bg-secondary) 86%, var(--bg-tertiary));
  backdrop-filter: blur(8px);
  border-bottom: 1px solid var(--border-color);
}

.dep-group-header {
  background: color-mix(in srgb, var(--bg-tertiary) 56%, transparent);
}

.largest-grid {
  display: grid;
  grid-template-columns: 2rem 4.25rem minmax(0, 1fr) 6.5rem 5.5rem;
  align-items: center;
  gap: 0.5rem;
}

.tex-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 10rem 8.5rem 5.5rem 5.5rem;
  align-items: center;
  gap: 0.625rem;
}

.dep-flat-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 2rem minmax(0, 1.35fr) 5.25rem;
  align-items: center;
  gap: 0.5rem;
}

.dep-group-row {
  display: grid;
  grid-template-columns: 1.25rem minmax(0, 1fr) auto;
  align-items: center;
  gap: 0.5rem;
}

.unused-grid {
  display: grid;
  grid-template-columns: 4.25rem minmax(0, 1fr) 4.25rem 5.5rem;
  align-items: center;
  gap: 0.5rem;
}

.pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 11px;
  line-height: 1.25;
  padding: 2px 7px;
  border-radius: 999px;
  font-weight: 500;
  white-space: nowrap;
}

.pill-resolved,
.pill-accent {
  background: var(--accent-wash);
  color: var(--accent-fg);
}

.pill-builtin,
.pill-muted {
  background: color-mix(in srgb, var(--text-secondary) 16%, transparent);
  color: var(--text-secondary);
}

.pill-missing {
  background: color-mix(in srgb, var(--danger-text) 18%, transparent);
  color: var(--danger-text);
}

.pill-warn {
  background: color-mix(in srgb, var(--warning-text) 18%, transparent);
  color: var(--warning-text);
}

@media (max-width: 780px) {
  .tex-grid {
    grid-template-columns: minmax(0, 1fr) 7.5rem 6rem 5rem;
  }
  .tex-grid > :nth-child(4) {
    display: none;
  }
  .largest-grid {
    grid-template-columns: 1.75rem 3.75rem minmax(0, 1fr) 5rem;
  }
  .largest-grid > :nth-child(4) {
    display: none;
  }
  .dep-flat-grid {
    grid-template-columns: minmax(0, 1fr) 1.5rem minmax(0, 1.2fr) 4.5rem;
  }
}
</style>
