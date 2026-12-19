import { readFileSync } from 'node:fs';
import { applyPatch } from 'diff';
import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
import tailwindcss from '@tailwindcss/vite';

export default defineConfig({
  root: 'src',
  base: './',
  // Keep dev and production on the same pinned WebWallGL adapter.
  optimizeDeps: { exclude: ['webwallgl'] },
  plugins: [
    vue(), tailwindcss(),
    {
      name: 'scene-webwallgl',
      enforce: 'pre',
      transform(code, id) {
        if (!id.split('?')[0].replace(/\\/g, '/').endsWith('/webwallgl/webwallgl.mjs')) return;
        const file = new URL('./patches/webwallgl@3.3.0.patch', import.meta.url);
        const result = applyPatch(code, readFileSync(file, 'utf8'));
        if (result === false) throw new Error('WebWallGL 3.3.0 adapter no longer applies');
        return result;
      }
    }
  ],
  server: { host: 'localhost', port: 1420, strictPort: true },
  build: { outDir: '../dist', emptyOutDir: true }
});
