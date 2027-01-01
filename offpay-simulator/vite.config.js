import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
// Proxying /api avoids needing CORS config in Spring Boot.
export default defineConfig({ plugins: [react()], server: { proxy: { '/api': 'http://localhost:8080' } } });
