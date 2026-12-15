import { defineConfig, type Plugin } from 'vite';
import react from '@vitejs/plugin-react';

/**
 * Strips crossorigin attributes from same-origin <script> and <link rel="stylesheet"> tags
 * to prevent Safari / iOS WebKit Service Worker synthetic-CORS module import errors
 * ("Importing a module script failed") and Capacitor local asset quirks.
 */
function stripSameOriginCrossorigin(): Plugin {
  return {
    name: 'strip-same-origin-crossorigin',
    enforce: 'post',
    transformIndexHtml(html) {
      return html
        .replace(/<script\s+type="module"\s+crossorigin\s+/g, '<script type="module" ')
        .replace(/<link\s+rel="stylesheet"\s+crossorigin\s+/g, '<link rel="stylesheet" ');
    },
  };
}

export default defineConfig({
  base: './',
  plugins: [react(), stripSameOriginCrossorigin()],
  build: {
    outDir: 'dist',
    sourcemap: false,
    target: 'es2022',
    cssCodeSplit: false,
    modulePreload: false,
    chunkSizeWarningLimit: 2000,
    rollupOptions: {
      output: {
        inlineDynamicImports: true,
      },
    },
  },
  server: {
    port: 5173,
    host: true,
  },
});
