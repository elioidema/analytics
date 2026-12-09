/**
 * Encodes and decodes NavigationState + active project/dashboard
 * to and from URL query parameters so every analytics view is bookmarkable
 * and works with browser Back / Forward navigation.
 */

export function readUrlState() {
  const params = new URLSearchParams(window.location.search);
  const project = params.get("p") || "";
  const dashFile = params.get("d") || "";
  const encoded = params.get("s");
  let nav = null;
  if (encoded) {
    try {
      nav = JSON.parse(encoded);
    } catch {
      nav = null;
    }
  }
  return { project, dashFile, nav };
}

export function writeUrlState(project, dashFile, navState, replace = false) {
  if (!project) return;
  const params = new URLSearchParams();
  params.set("p", project);
  if (dashFile) params.set("d", dashFile);

  if (navState) {
    // Only persist non-empty fields to keep URLs compact and readable
    const compact = {};
    if (navState.q) compact.q = navState.q;
    if (navState.filters && Object.keys(navState.filters).length > 0) compact.filters = navState.filters;
    if (navState.hierFilter && Object.keys(navState.hierFilter).length > 0) compact.hierFilter = navState.hierFilter;
    if (navState.rangeFilters && Object.keys(navState.rangeFilters).length > 0) compact.rangeFilters = navState.rangeFilters;
    if (navState.rollup) compact.rollup = true;
    if (navState.sort) compact.sort = navState.sort;
    if (navState.page > 0) compact.page = navState.page;
    if (Object.keys(compact).length > 0) {
      params.set("s", JSON.stringify(compact));
    }
  }

  const nextUrl = `${window.location.pathname}?${params.toString()}`;
  if (window.location.search !== `?${params.toString()}`) {
    if (replace) {
      window.history.replaceState(null, "", nextUrl);
    } else {
      window.history.pushState(null, "", nextUrl);
    }
  }
}

/**
 * Guards dashboard loading so switching projects can never request a stale
 * dashboard filename from the previously selected project (preventing 404s).
 */
export function shouldLoadDashboard(project, dashFile, dashboards) {
  return Boolean(
    project &&
    dashFile &&
    Array.isArray(dashboards) &&
    dashboards.includes(dashFile)
  );
}

/**
 * Picks the next active dashboard file for a newly loaded project dashboard list.
 */
export function resolveDashboardSelection(files, requestedDashFile = "") {
  const list = Array.isArray(files) ? files : [];
  if (requestedDashFile && list.includes(requestedDashFile)) {
    return { dashFile: requestedDashFile, consumedRequested: true };
  }
  return { dashFile: list[0] || "", consumedRequested: false };
}
