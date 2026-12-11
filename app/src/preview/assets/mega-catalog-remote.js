/* Replaces the bundled catalogue with the one downloaded together with beta-radio.bin. */
(() => {
  try {
    const bridge = window.RetroAndroid;
    const remote = bridge && bridge.indexCatalog ? bridge.indexCatalog() : "";
    if (!remote) return;
    const catalog = JSON.parse(remote);
    if (catalog && Array.isArray(catalog.games) && catalog.games.length) window.MegaCatalog = catalog;
  } catch (error) {
    // Keep the bundled catalogue.
  }
})();
