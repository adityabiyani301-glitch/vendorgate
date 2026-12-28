import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

// The finished website is placed inside the Java app, so there is one app and one address.
export default defineConfig({
  plugins: [react()],
  server: { port: 5173, proxy: { '/api': 'http://localhost:8080', '/brand': 'http://localhost:8080' } },
  build: { outDir: '../backend/src/main/resources/static', emptyOutDir: true },
})
