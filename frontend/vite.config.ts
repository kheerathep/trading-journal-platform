import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import tailwindcss from '@tailwindcss/vite';

export default defineConfig({
  plugins: [react(), tailwindcss()],
  server: {
    port: 5173,
    strictPort: true,
  },
  build: {
    rollupOptions: {
      output: {
        manualChunks: {
          'react-vendor': ['react', 'react-dom', 'react-router-dom'],
          'query-forms': ['@tanstack/react-query', 'react-hook-form', '@hookform/resolvers', 'zod'],
          'charts-vendor': ['recharts'],
        },
      },
    },
  },
});
