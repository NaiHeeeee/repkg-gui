import { defineConfig } from 'vite';
import vue from '@vitejs/plugin-vue';
import tailwindcss from '@tailwindcss/vite';

export default defineConfig({
  root: 'src',
  base: './',
  plugins: [vue(), tailwindcss()],
  server: { host: 'localhost', port: 1420, strictPort: true },
  build: { outDir: '../dist', emptyOutDir: true }
});
