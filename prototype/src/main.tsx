import React from "react";
import { createRoot } from "react-dom/client";
import App from "./project/Project";
import "./styles.css";
import "./project/shell.css";
import "./project/canvas.css";
import "./project/inspector.css";
import "./project/explorer.css";
import Reading from "./reading/Reading";
import "./reading/reading.css";

const root = createRoot(document.getElementById("root")!);
function render() {
  const reading = location.hash !== "#project";
  document.title = reading ? "Lessplain · 图内阅读" : "Lessplain · 项目理解与审查";
  root.render(<React.StrictMode>{reading ? <Reading /> : <App />}</React.StrictMode>);
}
window.addEventListener("hashchange", render);
render();
