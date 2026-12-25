// Apply the saved theme before loading the workbench. Storage is optional.
try {
  if (localStorage.getItem("agenttrust.theme") === "dark") {
    document.documentElement.dataset.theme = "dark";
  }
} catch {
  // Keep the default theme when the browser blocks storage.
}
