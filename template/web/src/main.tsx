import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { App, createAppRouter } from "./router";
import "./index.css";

const root = document.getElementById("root")!;
const router = createAppRouter();
const app = (
  <StrictMode>
    <App router={router} />
  </StrictMode>
);

// A page of prerender.txt is there as HTML already. It stays until the code to draw it again is loaded.
const ready = root.dataset.ssr === window.location.pathname ? router.load() : Promise.resolve();
ready.then(() => createRoot(root).render(app));
