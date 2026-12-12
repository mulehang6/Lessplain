import React from "react";
import { createRoot } from "react-dom/client";
import App from "./project/Project";
import "./styles.css";
import "./project/shell.css";
import "./project/canvas.css";
import "./project/inspector.css";
import "./project/explorer.css";

createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
