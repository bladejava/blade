import tailwindcss from "@tailwindcss/vite";
import { tanstackRouter } from "@tanstack/router-plugin/vite";
import react from "@vitejs/plugin-react";
import { defineConfig } from "vite";

const apiTarget = "http://127.0.0.1:9000";

export default defineConfig(({ mode }) => ({
  // The development build of `blade run` is not minified, so its size says nothing.
  build: { chunkSizeWarningLimit: mode === "development" ? 4000 : 500 },
  // Each file in src/routes is a page, loaded when it is opened.
  plugins: [tanstackRouter({ target: "react", autoCodeSplitting: true }), react(), tailwindcss()],
  resolve: {
    alias: {
      "@": new URL("./src", import.meta.url).pathname,
    },
  },
  server: {
    proxy: {
      "/api": apiTarget,
      "/health": apiTarget,
    },
  },
}));
