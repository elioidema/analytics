// Interactive screenshot showcase tabs
document.querySelectorAll("[data-showcase-tab]").forEach((btn) => {
  btn.addEventListener("click", () => {
    const target = btn.getAttribute("data-showcase-tab");
    document.querySelectorAll("[data-showcase-tab]").forEach((b) => {
      const isActive = b === btn;
      b.classList.toggle("active", isActive);
      b.setAttribute("aria-selected", String(isActive));
    });
    document.querySelectorAll("[data-showcase-panel]").forEach((p) => {
      p.classList.toggle("active", p.getAttribute("data-showcase-panel") === target);
    });
  });
});

// Interactive source ingestion YAML tabs (CSV / JSONL / JDBC)
document.querySelectorAll("[data-code-tab]").forEach((btn) => {
  btn.addEventListener("click", () => {
    const target = btn.getAttribute("data-code-tab");
    const box = btn.closest(".code-box");
    box.querySelectorAll("[data-code-tab]").forEach((b) => b.classList.toggle("active", b === btn));
    box.querySelectorAll("[data-code-pane]").forEach((p) => {
      p.classList.toggle("active", p.getAttribute("data-code-pane") === target);
    });
  });
});

// Copy-to-clipboard buttons
document.querySelectorAll("[data-copy-btn]").forEach((btn) => {
  btn.addEventListener("click", () => {
    const box = btn.closest(".code-box");
    const activePane = box.querySelector(".code-pane.active pre") || box.querySelector("pre");
    if (!activePane) return;
    navigator.clipboard?.writeText(activePane.textContent.trim()).then(() => {
      const orig = btn.textContent;
      btn.textContent = "Copied!";
      setTimeout(() => { btn.textContent = orig; }, 1400);
    });
  });
});
