(function medosReferenceContentScript() {
  const API_BASE = "http://127.0.0.1:8002";
  const DEFAULT_DB = "step2";
  const MAX_TEXT_CHARS = 90000;
  const MAX_MATCHES = 280;
  const RESCAN_DELAY_MS = 850;
  const NODE_SEPARATOR = "\nMEDOSNODESEPARATOR\n";
  const UNDERLINES_STORAGE_KEY = "medos:underlines";

  function isMedosAppPage() {
    const host = location.hostname;
    const localHost = host === "localhost" || host === "127.0.0.1";
    return (
      document.documentElement.dataset.medosApp === "true" ||
      Boolean(document.querySelector(".shell-frame, .qbank-exam-shell, .qbank-tutor-layout")) ||
      (localHost && /^MedOS\b/i.test(document.title || "")) ||
      (localHost && location.pathname.startsWith("/qbank"))
    );
  }

  if (isMedosAppPage()) {
    return;
  }

  // Local cache of the setting — updated via storage listener
  let underlinesEnabled = true;
  chrome.storage.local.get([UNDERLINES_STORAGE_KEY], (result) => {
    underlinesEnabled = result[UNDERLINES_STORAGE_KEY] !== "off";
  });
  const SKIP_TAGS = new Set([
    "A",
    "BUTTON",
    "CANVAS",
    "CODE",
    "HEAD",
    "IFRAME",
    "IMG",
    "INPUT",
    "NOSCRIPT",
    "OPTION",
    "PRE",
    "SCRIPT",
    "SELECT",
    "STYLE",
    "SVG",
    "TEXTAREA",
    "VIDEO",
  ]);

  let observer = null;
  let scanTimer = null;
  let scanToken = 0;
  let scanInFlight = false;
  let tooltipEl = null;
  let tooltipTarget = null;
  let tooltipShowTimer = null;
  let tooltipHideTimer = null;
  let selectionTimer = null;
  let lastSelectionText = "";

  function shouldSkipNode(node) {
    const element = node.nodeType === Node.ELEMENT_NODE ? node : node.parentElement;
    if (!element) {
      return true;
    }
    if (element.closest(".medos-ext-ref, .medos-ext-tooltip")) {
      return true;
    }
    for (let current = element; current; current = current.parentElement) {
      if (SKIP_TAGS.has(current.tagName)) {
        return true;
      }
      if (current.isContentEditable) {
        return true;
      }
      const style = window.getComputedStyle(current);
      if (style.display === "none" || style.visibility === "hidden") {
        return true;
      }
    }
    return false;
  }

  function collectTextNodes(root) {
    const walker = document.createTreeWalker(
      root,
      NodeFilter.SHOW_TEXT,
      {
        acceptNode(node) {
          if (!node.nodeValue || !node.nodeValue.trim()) {
            return NodeFilter.FILTER_REJECT;
          }
          return shouldSkipNode(node) ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT;
        },
      },
    );

    const nodes = [];
    let node = walker.nextNode();
    while (node) {
      nodes.push(node);
      node = walker.nextNode();
    }
    return nodes;
  }

  function buildScanText(nodes) {
    let text = "";
    const ranges = [];
    for (const node of nodes) {
      if (text.length >= MAX_TEXT_CHARS) {
        break;
      }
      const value = node.nodeValue || "";
      if (!value) {
        continue;
      }
      if (text.length > 0) {
        text += NODE_SEPARATOR;
      }
      const remaining = MAX_TEXT_CHARS - text.length;
      const clipped = value.slice(0, Math.max(0, remaining));
      const start = text.length;
      text += clipped;
      ranges.push({ node, start, end: start + clipped.length });
    }
    return { text, ranges };
  }

  function removeExistingMarks() {
    hideTooltip(true);
    const marks = Array.from(document.querySelectorAll(".medos-ext-ref"));
    for (const mark of marks) {
      const parent = mark.parentNode;
      if (!parent) {
        continue;
      }
      parent.replaceChild(document.createTextNode(mark.textContent || ""), mark);
      parent.normalize();
    }
  }

  function normalizeSource(source) {
    if (source === "amboss" || source === "qbank" || source === "utd" || source === "cliniccons" || source === "drug") {
      return source;
    }
    return "reference";
  }

  function escapeHtml(value) {
    return String(value || "")
      .replaceAll("&", "&amp;")
      .replaceAll("<", "&lt;")
      .replaceAll(">", "&gt;")
      .replaceAll('"', "&quot;")
      .replaceAll("'", "&#039;");
  }

  function sourceLabel(source) {
    if (source === "qbank") {
      return "UWorld";
    }
    if (source === "utd") {
      return "UpToDate";
    }
    if (source === "cliniccons") {
      return "Algorithm";
    }
    if (source === "amboss") {
      return "AMBOSS";
    }
    if (source === "drug") {
      return "Drug Ref";
    }
    return "Reference";
  }

  function sourceBadge(source) {
    if (source === "qbank") {
      return "UW";
    }
    if (source === "utd") {
      return "UTD";
    }
    if (source === "cliniccons") {
      return "ALG";
    }
    if (source === "amboss") {
      return "AMB";
    }
    if (source === "drug") {
      return "DRUG";
    }
    return "REF";
  }

  function isDrugTooltipData(data) {
    return data && (data.source === "drug" || data.kind === "drug" || data.drug_card || /medos-drug-card/.test(data.html || ""));
  }

  function renderDrugCard(data) {
    const card = data && data.drug_card;
    if (!card) {
      return data && data.html ? `<div class="medos-ext-tooltip-html">${data.html}</div>` : "";
    }
    const uses = Array.isArray(card.common_uses) ? card.common_uses.filter(Boolean).slice(0, 5) : [];
    return `
      <div class="medos-ext-tooltip-html">
        <div class="medos-drug-card">
          ${card.drug_class ? `<section class="medos-drug-row medos-drug-class"><span class="medos-drug-label">Class:</span><strong>${escapeHtml(card.drug_class)}</strong></section>` : ""}
          ${card.adult_dose ? `<section class="medos-drug-row medos-drug-dose"><span class="medos-drug-label">Adult dose:</span><p>${escapeHtml(card.adult_dose)}</p></section>` : ""}
          ${uses.length ? `<section class="medos-drug-row medos-drug-uses"><span class="medos-drug-label">Common uses:</span><ul>${uses.map((item) => `<li>${escapeHtml(item)}</li>`).join("")}</ul></section>` : ""}
          ${card.has_black_box || card.black_box ? `<section class="medos-drug-row medos-drug-warning"><span class="medos-drug-label">Black box:</span><p>${escapeHtml(card.black_box || "Black-box warning present in the local drug reference database.")}</p></section>` : ""}
        </div>
      </div>
    `;
  }

  function rangeForMatch(match, nodeRange) {
    const start = Math.max(match.start, nodeRange.start);
    const end = Math.min(match.end, nodeRange.end);
    if (start >= end) {
      return null;
    }
    return {
      start: start - nodeRange.start,
      end: end - nodeRange.start,
      term: match.term || "",
      source: normalizeSource(match.source || ""),
      kind: match.kind || "",
    };
  }

  function wrapTextNode(node, ranges) {
    const text = node.nodeValue || "";
    const sorted = ranges
      .filter((range) => range.start < range.end && range.start >= 0 && range.end <= text.length)
      .sort((a, b) => a.start - b.start || b.end - a.end);
    if (!sorted.length) {
      return;
    }

    const fragment = document.createDocumentFragment();
    let cursor = 0;
    for (const range of sorted) {
      if (range.start < cursor) {
        continue;
      }
      if (range.start > cursor) {
        fragment.appendChild(document.createTextNode(text.slice(cursor, range.start)));
      }
      const span = document.createElement("span");
      span.className = `medos-ext-ref medos-ext-ref-source-${range.source}`;
      span.dataset.medosTerm = range.term || text.slice(range.start, range.end);
      span.dataset.medosSource = range.source;
      span.dataset.medosKind = range.kind;
      span.textContent = text.slice(range.start, range.end);
      fragment.appendChild(span);
      cursor = range.end;
    }
    if (cursor < text.length) {
      fragment.appendChild(document.createTextNode(text.slice(cursor)));
    }
    node.parentNode.replaceChild(fragment, node);
  }

  function wrapMatches(matches, ranges) {
    const byNode = new Map();
    for (const match of matches) {
      for (const nodeRange of ranges) {
        if (nodeRange.end <= match.start) {
          continue;
        }
        if (nodeRange.start >= match.end) {
          break;
        }
        const local = rangeForMatch(match, nodeRange);
        if (!local) {
          continue;
        }
        const list = byNode.get(nodeRange.node) || [];
        list.push(local);
        byNode.set(nodeRange.node, list);
      }
    }
    for (const [node, nodeRanges] of byNode.entries()) {
      if (node.isConnected && node.parentNode) {
        wrapTextNode(node, nodeRanges);
      }
    }
  }

  async function fetchMatches(text) {
    const response = await fetch(`${API_BASE}/reference/scan?db=${encodeURIComponent(DEFAULT_DB)}`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ text, limit: MAX_MATCHES }),
    });
    if (!response.ok) {
      throw new Error(`MedOS scan failed: ${response.status}`);
    }
    const data = await response.json();
    return Array.isArray(data.matches) ? data.matches : [];
  }

  async function scanPage() {
    if (isMedosAppPage()) {
      removeExistingMarks();
      if (observer) {
        observer.disconnect();
      }
      return;
    }

    // Always clear marks first so toggling off instantly cleans the page
    removeExistingMarks();

    if (!underlinesEnabled) {
      return; // feature is off — marks removed, nothing more to do
    }

    if (scanInFlight) {
      scheduleScan(RESCAN_DELAY_MS);
      return;
    }
    const token = ++scanToken;
    scanInFlight = true;
    if (observer) {
      observer.disconnect();
    }
    try {
      const nodes = collectTextNodes(document.body);
      const { text, ranges } = buildScanText(nodes);
      if (!text.trim()) {
        return;
      }
      const matches = await fetchMatches(text);
      if (token !== scanToken) {
        return;
      }
      wrapMatches(matches, ranges);
    } catch (error) {
      console.debug("[MedOS] reference scan skipped", error);
    } finally {
      scanInFlight = false;
      startObserver();
    }
  }

  function scheduleScan(delay = RESCAN_DELAY_MS) {
    clearTimeout(scanTimer);
    scanTimer = window.setTimeout(scanPage, delay);
  }

  function startObserver() {
    if (!document.body) {
      return;
    }
    if (isMedosAppPage()) {
      return;
    }
    if (observer) {
      observer.disconnect();
    }
    observer = new MutationObserver((mutations) => {
      if (mutations.every(isExtensionMutation)) {
        return;
      }
      scheduleScan();
    });
    observer.observe(document.body, { childList: true, subtree: true, characterData: true });
  }

  function isExtensionNode(node) {
    if (!node) {
      return false;
    }
    if (node.nodeType === Node.TEXT_NODE) {
      return Boolean(node.parentElement && node.parentElement.closest(".medos-ext-ref, .medos-ext-tooltip"));
    }
    if (node.nodeType !== Node.ELEMENT_NODE) {
      return false;
    }
    return Boolean(node.matches(".medos-ext-ref, .medos-ext-tooltip") || node.closest(".medos-ext-ref, .medos-ext-tooltip"));
  }

  function isExtensionMutation(mutation) {
    if (isExtensionNode(mutation.target)) {
      return true;
    }
    const changed = [...mutation.addedNodes, ...mutation.removedNodes];
    return changed.length > 0 && changed.every(isExtensionNode);
  }

  function openReferencePayload(payload) {
    chrome.runtime.sendMessage({ type: "MEDOS_OPEN_REFERENCE", payload }).catch(() => {});
  }

  function openReference(target) {
    const payload = {
      term: target.dataset.medosTerm || target.textContent || "",
      source: target.dataset.medosSource || "reference",
      kind: target.dataset.medosKind || "",
      db: DEFAULT_DB,
      pageUrl: location.href,
      pageTitle: document.title,
    };
    openReferencePayload(payload);
  }

  function tooltipPayloadFromTarget(target) {
    return {
      term: target.dataset.medosTerm || target.textContent || "",
      source: target.dataset.medosSource || "reference",
      kind: target.dataset.medosKind || "",
      db: DEFAULT_DB,
      pageUrl: location.href,
      pageTitle: document.title,
    };
  }

  function ensureTooltip() {
    if (tooltipEl && tooltipEl.isConnected) {
      return tooltipEl;
    }
    tooltipEl = document.createElement("div");
    tooltipEl.className = "medos-ext-tooltip";
    tooltipEl.addEventListener("mouseenter", () => clearTimeout(tooltipHideTimer));
    tooltipEl.addEventListener("mouseleave", () => hideTooltip());
    tooltipEl.addEventListener("click", (event) => {
      const action = event.target && event.target.closest && event.target.closest("[data-medos-tooltip-open]");
      event.preventDefault();
      event.stopPropagation();
      if (!action) {
        if (tooltipTarget && tooltipTarget.isConnected) {
          openReference(tooltipTarget);
        }
        return;
      }
      const payload = {
        term: action.dataset.term || "",
        source: action.dataset.source || "reference",
        kind: action.dataset.kind || "",
        href: action.dataset.href || "",
        db: DEFAULT_DB,
        pageUrl: location.href,
        pageTitle: document.title,
      };
      openReferencePayload(payload);
    });
    document.documentElement.appendChild(tooltipEl);
    return tooltipEl;
  }

  function positionTooltip(target) {
    if (!tooltipEl) {
      return;
    }
    const rect = target.getBoundingClientRect();
    const width = Math.min(420, window.innerWidth - 24);
    tooltipEl.style.width = `${width}px`;
    const left = Math.max(12, Math.min(rect.left, window.innerWidth - width - 12));
    let top = rect.bottom + 10;
    const height = Math.min(tooltipEl.offsetHeight || 320, window.innerHeight - 24);
    if (top + height > window.innerHeight - 12) {
      top = Math.max(12, rect.top - height - 10);
    }
    tooltipEl.style.left = `${left}px`;
    tooltipEl.style.top = `${top}px`;
  }

  async function loadTooltip(payload) {
    const params = new URLSearchParams({
      term: payload.term,
      db: DEFAULT_DB,
      source: payload.source || "amboss",
      limit: "8",
    });
    const response = await fetch(`${API_BASE}/reference/tooltip?${params.toString()}`);
    if (!response.ok) {
      throw new Error(`tooltip failed: ${response.status}`);
    }
    return response.json();
  }

  function renderTooltipLoading(target, payload) {
    const el = ensureTooltip();
    el.innerHTML = `
      <div class="medos-ext-tooltip-brand medos-ext-tooltip-brand-${escapeHtml(payload.source)}">${escapeHtml(sourceLabel(payload.source))}</div>
      <h3 class="medos-ext-tooltip-title">${escapeHtml(payload.term)}</h3>
      <p class="medos-ext-tooltip-abstract">Loading MedOS reference...</p>
    `;
    positionTooltip(target);
  }

  function renderTooltip(target, payload, data) {
    const el = ensureTooltip();
    const isDrug = isDrugTooltipData(data);
    const source = isDrug ? "drug" : normalizeSource(data.source || payload.source || "reference");
    const matches = Array.isArray(data.matches) ? data.matches.slice(0, 5) : [];
    const media = Array.isArray(data.media) ? data.media.slice(0, 3) : [];
    el.innerHTML = `
      <div class="medos-ext-tooltip-brand medos-ext-tooltip-brand-${escapeHtml(source)}">${escapeHtml(sourceLabel(source))}</div>
      <h3 class="medos-ext-tooltip-title">${escapeHtml(data.title || payload.term)}</h3>
      ${data.abstract && !isDrug ? `<p class="medos-ext-tooltip-abstract">${escapeHtml(data.abstract)}</p>` : ""}
      ${isDrug ? renderDrugCard(data) : (data.html ? `<div class="medos-ext-tooltip-html">${data.html}</div>` : "")}
      ${media.length ? `<div class="medos-ext-tooltip-media">${media.map((item) => `<img src="${escapeHtml(API_BASE + item.url)}" alt="${escapeHtml(item.title || data.title || payload.term)}">`).join("")}</div>` : ""}
      ${matches.length ? `<div class="medos-ext-tooltip-actions">${matches.map((match) => `
        <button class="medos-ext-tooltip-action" type="button" data-medos-tooltip-open="1" data-term="${escapeHtml(payload.term)}" data-source="${escapeHtml(match.source || source)}" data-kind="${escapeHtml(match.kind || "")}" data-href="${escapeHtml(match.href || "")}">
          <span class="medos-ext-tooltip-badge">${escapeHtml(sourceBadge(match.source || source))}</span>
          <span class="medos-ext-tooltip-action-title">${escapeHtml(match.title || match.href || "Open source")}</span>
          <span>${escapeHtml(match.kind || "")}</span>
        </button>
      `).join("")}</div>` : ""}
      <button class="medos-ext-tooltip-open" type="button" data-medos-tooltip-open="1" data-term="${escapeHtml(payload.term)}" data-source="${escapeHtml(source)}" data-kind="${escapeHtml(payload.kind || "")}">Open in MedOS side panel</button>
    `;
    positionTooltip(target);
  }

  function showTooltip(target) {
    clearTimeout(tooltipHideTimer);
    clearTimeout(tooltipShowTimer);
    tooltipTarget = target;
    tooltipShowTimer = window.setTimeout(async () => {
      if (!tooltipTarget || tooltipTarget !== target || !target.isConnected) {
        return;
      }
      const payload = tooltipPayloadFromTarget(target);
      renderTooltipLoading(target, payload);
      try {
        const data = await loadTooltip(payload);
        if (tooltipTarget === target && target.isConnected) {
          renderTooltip(target, payload, data);
        }
      } catch (_error) {
        if (tooltipTarget === target) {
          const el = ensureTooltip();
          el.innerHTML = `
            <div class="medos-ext-tooltip-brand medos-ext-tooltip-brand-${escapeHtml(payload.source)}">${escapeHtml(sourceLabel(payload.source))}</div>
            <h3 class="medos-ext-tooltip-title">${escapeHtml(payload.term)}</h3>
            <p class="medos-ext-tooltip-abstract">MedOS reference is not available.</p>
          `;
          positionTooltip(target);
        }
      }
    }, 180);
  }

  function hideTooltip(immediate = false) {
    clearTimeout(tooltipShowTimer);
    clearTimeout(tooltipHideTimer);
    const remove = () => {
      tooltipTarget = null;
      if (tooltipEl) {
        tooltipEl.remove();
      }
    };
    if (immediate) {
      remove();
      return;
    }
    tooltipHideTimer = window.setTimeout(remove, 220);
  }

  function selectedText() {
    const selection = window.getSelection();
    if (!selection || selection.isCollapsed) {
      return "";
    }
    const text = selection.toString().replace(/\s+/g, " ").trim();
    if (text.length < 2 || text.length > 140) {
      return "";
    }
    return text;
  }

  function sendSelection() {
    clearTimeout(selectionTimer);
    selectionTimer = window.setTimeout(() => {
      const term = selectedText();
      if (!term || term === lastSelectionText) {
        return;
      }
      lastSelectionText = term;
      chrome.runtime.sendMessage({
        type: "MEDOS_SELECTION_CHANGED",
        payload: {
          term,
          source: "amboss",
          db: DEFAULT_DB,
          pageUrl: location.href,
          pageTitle: document.title,
        },
      }).catch(() => {});
    }, 180);
  }

  document.addEventListener("click", (event) => {
    const target = event.target && event.target.closest && event.target.closest(".medos-ext-ref");
    if (!target) {
      return;
    }
    event.preventDefault();
    event.stopPropagation();
    openReference(target);
  }, true);

  document.addEventListener("mouseover", (event) => {
    if (!underlinesEnabled) return;
    const target = event.target && event.target.closest && event.target.closest(".medos-ext-ref");
    if (target) {
      showTooltip(target);
    }
  }, true);

  document.addEventListener("mouseout", (event) => {
    const target = event.target && event.target.closest && event.target.closest(".medos-ext-ref");
    if (!target) {
      return;
    }
    const next = event.relatedTarget;
    if (next && next.closest && next.closest(".medos-ext-tooltip")) {
      return;
    }
    hideTooltip();
  }, true);

  document.addEventListener("mouseup", sendSelection, true);
  document.addEventListener("keyup", sendSelection, true);

  chrome.runtime.onMessage.addListener((message, _sender, sendResponse) => {
    if (message && message.type === "MEDOS_RESCAN_PAGE") {
      scheduleScan(50);
      sendResponse({ ok: true });
      return true;
    }
    return false;
  });

  // When sidepanel toggles the underlines setting, update local state and re-scan immediately
  chrome.storage.onChanged.addListener((changes, area) => {
    if (area !== "local" || !(UNDERLINES_STORAGE_KEY in changes)) return;
    underlinesEnabled = changes[UNDERLINES_STORAGE_KEY].newValue !== "off";
    // Rescan so marks appear/disappear without waiting for next mutation
    clearTimeout(scanTimer);
    scanPage();
  });

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", () => scheduleScan(150), { once: true });
  } else {
    scheduleScan(150);
  }
})();
