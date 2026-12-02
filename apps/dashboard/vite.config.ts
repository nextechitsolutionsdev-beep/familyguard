import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

// During development (`npm run dev`) API calls are forwarded to the local backend.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: { '/v1': 'http://localhost:8080', '/health': 'http://localhost:8080' },
  },
  build: { outDir: 'dist', sourcemap: false },
  test: { environment: 'node' },
} as any);
