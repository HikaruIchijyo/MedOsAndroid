const LAST_REFERENCE_KEY = "medos:lastReference";

chrome.runtime.onInstalled.addListener(() => {
  if (chrome.sidePanel && chrome.sidePanel.setPanelBehavior) {
    chrome.sidePanel.setPanelBehavior({ openPanelOnActionClick: true }).catch(() => {});
  }
});

chrome.action.onClicked.addListener(async (tab) => {
  if (!tab || !tab.id || !chrome.sidePanel) {
    return;
  }
  await chrome.sidePanel.open({ tabId: tab.id }).catch(() => {});
});

function setLastReference(payload) {
  const record = {
    ...payload,
    updatedAt: Date.now(),
  };
  return chrome.storage.session.set({ [LAST_REFERENCE_KEY]: record });
}

chrome.runtime.onMessage.addListener((message, sender, sendResponse) => {
  if (!message || typeof message !== "object") {
    return false;
  }

  if (message.type === "MEDOS_OPEN_REFERENCE") {
    const tabId = sender && sender.tab && sender.tab.id;
    const payload = message.payload || {};
    if (tabId && chrome.sidePanel) {
      chrome.sidePanel.open({ tabId }).catch(() => {});
    }
    setLastReference(payload)
      .then(() => {
        chrome.runtime.sendMessage({ type: "MEDOS_REFERENCE_SELECTED", payload }).catch(() => {});
        sendResponse({ ok: true });
      })
      .catch((error) => sendResponse({ ok: false, error: String(error) }));
    return true;
  }

  if (message.type === "MEDOS_SELECTION_CHANGED") {
    const payload = message.payload || {};
    chrome.storage.session.set({ "medos:lastSelection": { ...payload, updatedAt: Date.now() } })
      .then(() => {
        chrome.runtime.sendMessage({ type: "MEDOS_SELECTION_CHANGED", payload }).catch(() => {});
        sendResponse({ ok: true });
      })
      .catch((error) => sendResponse({ ok: false, error: String(error) }));
    return true;
  }

  return false;
});
