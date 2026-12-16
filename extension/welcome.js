"use strict";
// Zapnutí a vypnutí podpory SDAT. Background na změnu v storage.local reaguje sám (settings.js).
const KEY = "sdatEnabled";
const state = document.getElementById("state");
const toggle = document.getElementById("toggle");

function show(enabled) {
  state.textContent = enabled
    ? "Podpora SDAT je zapnutá."
    : "Podpora SDAT je vypnutá. Dokud ji nezapnete, LibreSDAT nic nedělá a v SDAT podepisovat nejde.";
  state.className = "state " + (enabled ? "on" : "off");
  toggle.textContent = enabled ? "Vypnout" : "Zapnout";
  toggle.disabled = false;
}

let current = false;
browser.storage.local.get(KEY).then((stored) => {
  current = stored[KEY] === true;
  show(current);
});
toggle.addEventListener("click", () => {
  toggle.disabled = true;
  browser.storage.local.set({ [KEY]: !current }).then(() => {
    current = !current;
    show(current);
  });
});
browser.storage.onChanged.addListener((changes, area) => {
  if (area === "local" && KEY in changes) {
    current = changes[KEY].newValue === true;
    show(current);
  }
});
