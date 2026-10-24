const reduceMotion = matchMedia("(prefers-reduced-motion: reduce)");

function withTransition(update) {
  if (document.startViewTransition && !reduceMotion.matches) document.startViewTransition(update);
  else update();
}

// The shade: pings fold into drafts and back. Tap, keyboard, or drag the handle.
const shade = document.querySelector(".shade");
const handle = shade.querySelector(".handle");
const handleLabel = handle.querySelector(".handle-label");

function setFolded(folded) {
  if ((shade.dataset.state === "drafts") === folded) return;
  withTransition(() => {
    shade.dataset.state = folded ? "drafts" : "pings";
    handleLabel.textContent = folded ? "Show as notifications" : "Fold into drafts";
  });
}

let dragStart = null;
let dragged = false;
handle.addEventListener("pointerdown", (e) => {
  dragStart = e.clientY;
  dragged = false;
  handle.setPointerCapture(e.pointerId);
});
handle.addEventListener("pointermove", (e) => {
  if (dragStart === null) return;
  const dy = e.clientY - dragStart;
  if (Math.abs(dy) < 32) return;
  dragged = true;
  dragStart = null;
  setFolded(dy < 0);
});
// A cancelled gesture fires no click, so it must not leave `dragged` set to swallow the next tap.
handle.addEventListener("pointercancel", () => { dragStart = null; dragged = false; });
for (const type of ["pointerup", "lostpointercapture"]) {
  handle.addEventListener(type, () => { dragStart = null; });
}
handle.addEventListener("click", () => {
  if (dragged) { dragged = false; return; }
  setFolded(shade.dataset.state !== "drafts");
});

// The ledger: money is whole centavos, as in the app.
const START_BALANCE = 2418000;
const balanceEl = document.querySelector("[data-balance]");
const balanceSr = document.querySelector("[data-balance-sr]");
const pendingEl = document.querySelector("[data-pending]");
const pendingText = document.querySelector("[data-pending-text]");
const resetBtn = document.querySelector("[data-reset]");
const rows = [...document.querySelectorAll(".row")];

const peso = new Intl.NumberFormat("en-PH", { maximumFractionDigits: 0 });

function money(centavos, signed) {
  const abs = Math.abs(centavos);
  const sign = centavos < 0 ? "−" : signed ? "+" : "";
  const cents = String(abs % 100).padStart(2, "0");
  return `${sign}₱${peso.format(Math.floor(abs / 100))}<small>.${cents}</small>`;
}

let shownBalance = START_BALANCE;
let frame = 0;

function animateBalance(target) {
  cancelAnimationFrame(frame);
  // The count-up is hidden from screen readers; announce only the final value.
  balanceSr.textContent = money(target).replace(/<\/?small>/g, "");
  if (reduceMotion.matches) {
    shownBalance = target;
    balanceEl.innerHTML = money(target);
    return;
  }
  const from = shownBalance;
  const start = performance.now();
  const step = (now) => {
    const t = Math.min(1, (now - start) / 700);
    shownBalance = Math.round(from + (target - from) * (1 - Math.pow(1 - t, 4)));
    balanceEl.innerHTML = money(shownBalance);
    if (t < 1) frame = requestAnimationFrame(step);
  };
  frame = requestAnimationFrame(step);
}

function render() {
  let confirmed = 0;
  let pending = 0;
  let open = 0;
  for (const row of rows) {
    const amount = Number(row.dataset.amount);
    if (row.classList.contains("done")) confirmed += amount;
    else { pending += amount; open += 1; }
  }
  animateBalance(START_BALANCE + confirmed);
  pendingEl.classList.toggle("clear", open === 0);
  pendingText.innerHTML = open === 0
    ? "<strong>All clear</strong>, nothing waiting"
    : `<strong>${open} to review</strong>, ${money(pending, true)} not counted`;
  resetBtn.hidden = open === rows.length;
}

for (const row of rows) {
  const button = row.querySelector(".confirm");
  const status = row.querySelector("[data-status]");
  button.addEventListener("click", () => {
    const done = !row.classList.contains("done");
    row.classList.toggle("done", done);
    button.setAttribute("aria-pressed", String(done));
    status.textContent = done ? "Confirmed" : "Needs review";
    render();
  });
}

resetBtn.addEventListener("click", () => {
  for (const row of rows) {
    if (row.classList.contains("done")) row.querySelector(".confirm").click();
  }
  rows[0].querySelector(".confirm").focus();
});

// Scroll reveal. Without IntersectionObserver, show everything.
const revealed = document.querySelectorAll("[data-reveal]");
if ("IntersectionObserver" in window) {
  const io = new IntersectionObserver((entries) => {
    for (const entry of entries) {
      if (!entry.isIntersecting) continue;
      entry.target.classList.add("in");
      io.unobserve(entry.target);
    }
  }, { rootMargin: "0px 0px -8% 0px" });
  revealed.forEach((el) => io.observe(el));
} else {
  revealed.forEach((el) => el.classList.add("in"));
}
