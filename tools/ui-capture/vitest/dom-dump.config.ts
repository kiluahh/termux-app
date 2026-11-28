import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import tsconfigPaths from 'vite-tsconfig-paths'

/** Render DSH client specs under jsdom and dump their DOM for screenshots. */
export default defineConfig({
  plugins: [
    tsconfigPaths({
      root: '/home/kilua/Programming/agent-termux/refs/deepseek-harness-master',
      projects: ['/home/kilua/Programming/agent-termux/refs/deepseek-harness-master/tsconfig.base.json'],
    }),
    react(),
  ],
  test: {
    environment: 'jsdom',
    globals: false,
    setupFiles: ['/home/kilua/Programming/agent-termux/super-termux/tools/ui-capture/vitest/dom-dump.setup.ts'],
    include: ['/home/kilua/Programming/agent-termux/refs/deepseek-harness-master/packages/client/**/tests/*.client.spec.tsx'],
    testTimeout: 30000,
    hookTimeout: 30000,
  },
})
