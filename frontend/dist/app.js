const app = document.querySelector("#app");
const account = document.querySelector("#account");
const cover = "/assets/residences.png";
const sessionKey = "property-auction-profile";

const roles = {
  SELLER: { name: "卖方", title: "我的房源", path: "/api/seller/listings", empty: "暂无房源，发布第一套房源后即可送审。" },
  REVIEWER: { name: "审核员", title: "待审房源", path: "/api/reviews/pending", empty: "当前没有待审核的房源。" },
  BIDDER: { name: "竞买人", title: "竞拍场次", path: "/api/auctions", empty: "当前没有已上架的场次。" },
};
const publishedPage = { title: "已发布房源", path: "/api/auctions", empty: "当前没有已发布的场次。" };
const searchFields = [
  ["title", "房源标题"], ["community", "小区"], ["address", "详细地址"], ["layout", "户型"],
  ["minArea", "最小面积（㎡）"], ["maxArea", "最大面积（㎡）"],
];

const phaseLabels = {
  PENDING: "待审核", REJECTED: "已驳回", APPROVED: "已上架", UPCOMING: "未开拍",
  OPEN: "竞拍中", CLOSING: "待落槌", SOLD: "已成交", UNSOLD: "已流拍", WITHDRAWN: "已撤销发布",
};

const demoAccounts = [
  ["seller_demo", "卖方"],
  ["reviewer_demo", "审核员"],
  ["buyer_a", "竞买人 A"],
  ["buyer_b", "竞买人 B"],
];

const numberFormat = new Intl.NumberFormat("zh-CN");
const timeFormat = new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai", month: "2-digit", day: "2-digit",
  hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: "h23",
});

let profile = readProfile();
let activeView = 0;
let detailPoll;

function readProfile() {
  try {
    const saved = JSON.parse(sessionStorage.getItem(sessionKey));
    return saved?.username && Object.hasOwn(roles, saved.role) ? saved : null;
  } catch {
    return null;
  }
}

function saveProfile(value) {
  profile = value;
  if (value) {
    sessionStorage.setItem(sessionKey, JSON.stringify(value));
  } else {
    sessionStorage.removeItem(sessionKey);
  }
}

function beginView() {
  clearInterval(detailPoll);
  return ++activeView;
}

function escapeHtml(value) {
  const replacements = { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" };
  return String(value ?? "").replace(/[&<>"']/g, (character) => replacements[character]);
}

function money(value) {
  return value == null ? "—" : "¥" + numberFormat.format(value);
}

function time(value) {
  return value ? timeFormat.format(new Date(value)) : "—";
}

function status(phase) {
  const value = Object.hasOwn(phaseLabels, phase) ? phase : "";
  return `<span class="status ${value}">${phaseLabels[value] ?? "状态未知"}</span>`;
}

function imageSource(value) {
  try {
    const url = new URL(value || cover, window.location.origin);
    return ["http:", "https:"].includes(url.protocol) ? url.href : cover;
  } catch {
    return cover;
  }
}

function propertyImage(value, className = "") {
  return `<img class="${className}" src="${escapeHtml(imageSource(value))}" alt="" loading="lazy" referrerpolicy="no-referrer">`;
}

function useImageFallback(container) {
  for (const image of container.querySelectorAll("img")) {
    image.addEventListener("error", () => { image.src = cover; }, { once: true });
  }
}

function notice(target, message, error = false) {
  target.textContent = message;
  target.classList.toggle("error", error);
  target.hidden = !message;
}

async function api(path, { method = "GET", body } = {}) {
  let response;
  try {
    response = await fetch(path, {
      method,
      credentials: "same-origin",
      headers: body === undefined ? undefined : { "Content-Type": "application/json" },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new Error("网络连接失败，请稍后重试。");
  }
  const result = await response.json().catch(() => null);
  if (!response.ok) {
    const error = new Error(result?.message || `请求失败（${response.status}）`);
    error.status = response.status;
    throw error;
  }
  return result;
}

function report(error, target, view) {
  if (view !== activeView) return;
  if (error.status === 401 && profile) {
    saveProfile(null);
    showLogin("登录已失效，请重新登录。");
  } else {
    notice(target, error.message, true);
  }
}

function renderAccount() {
  account.hidden = !profile;
  account.innerHTML = "";
  if (!profile) return;
  account.innerHTML = `
    <span class="account-identity"><strong>${escapeHtml(profile.username)}</strong><small>${roles[profile.role].name}</small></span>
    <button class="button secondary small" type="button">切换账号</button>
  `;
  account.querySelector("button").addEventListener("click", async (event) => {
    const button = event.currentTarget;
    button.disabled = true;
    try {
      const response = await fetch("/session/clear", { method: "POST" });
      if (!response.ok) throw new Error();
      saveProfile(null);
      showLogin();
    } catch {
      button.textContent = "重试切换";
      button.disabled = false;
    }
  });
}

function showLogin(message = "", registeredUsername = "") {
  const view = beginView();
  renderAccount();
  app.innerHTML = `
    <section class="login-layout" aria-labelledby="login-title">
      <div class="login-cover"><img src="${cover}" alt="现代住宅楼群"></div>
      <div class="login-panel">
        <h1 id="login-title">登录工作台</h1>
        <p>登录后进入对应角色的工作台。</p>
        <form class="login-form">
          <label class="field">用户名<input name="username" autocomplete="username" required></label>
          <label class="field">密码<input name="password" type="password" autocomplete="current-password" required></label>
          <p class="notice" role="status" hidden></p>
          <button class="button wide" type="submit">登录</button>
        </form>
        <button class="button text register-link" data-register type="button">注册账号</button>
        <section class="demo-options" aria-label="演示账号">
          <strong>选择演示账号</strong>
          <div class="demo-buttons">
            ${demoAccounts.map(([name, label]) => `<button class="button quiet small" data-demo="${name}" type="button">${label}</button>`).join("")}
          </div>
          <p class="demo-hint">演示密码 <code>demo-password</code></p>
        </section>
      </div>
    </section>
  `;
  const form = app.querySelector("form");
  const messageBox = form.querySelector(".notice");
  const button = form.querySelector('button[type="submit"]');
  notice(messageBox, message, Boolean(message) && !registeredUsername);
  if (registeredUsername) {
    form.elements.username.value = registeredUsername;
    form.elements.password.focus();
  }
  app.querySelector("[data-register]").addEventListener("click", () => openRegistration(view));

  for (const demo of app.querySelectorAll("[data-demo]")) {
    demo.addEventListener("click", () => {
      form.elements.username.value = demo.dataset.demo;
      form.elements.password.value = "demo-password";
      button.focus();
    });
  }

  form.addEventListener("submit", async (event) => {
    event.preventDefault();
    notice(messageBox, "");
    button.disabled = true;
    try {
      const user = await api("/api/login", {
        method: "POST",
        body: { username: form.elements.username.value.trim(), password: form.elements.password.value },
      });
      if (!user || !Object.hasOwn(roles, user.role)) throw new Error("该账号角色不可用。");
      if (view === activeView) {
        saveProfile(user);
        showDashboard();
      }
    } catch (error) {
      report(error, messageBox, view);
    } finally {
      button.disabled = false;
    }
  });
}

function openRegistration(view) {
  const dialog = openDialog("注册账号", `
    <div class="registration-fields">
      <label class="field">用户名<input name="username" maxlength="64" autocomplete="username" required></label>
      <label class="field">密码<input name="password" type="password" autocomplete="new-password" required></label>
      <fieldset class="registration-roles">
        <legend>账号角色</legend>
        <label><input type="radio" name="role" value="BIDDER" checked> 竞买人</label>
        <label><input type="radio" name="role" value="SELLER"> 卖方</label>
      </fieldset>
    </div>
  `, "提交注册");
  const form = dialog.querySelector("form");
  form.addEventListener("submit", (event) => {
    event.preventDefault();
    const username = form.elements.username.value.trim();
    void submitDialog(dialog, view, async () => {
      await api("/api/register", {
        method: "POST",
        body: { username, password: form.elements.password.value, role: form.elements.role.value },
      });
      dialog.addEventListener("close", () => {
        if (view === activeView) showLogin("注册成功，请登录。", username);
      }, { once: true });
    });
  });
}

function resultText(result) {
  if (result?.outcome === "SOLD") {
    return `成交价 ${money(result.finalPrice)} · ${result.winner?.displayName ?? ""}`;
  }
  return result?.outcome === "UNSOLD" ? "本场流拍" : "";
}

function auctionCard(row, canUnpublish) {
  const unpublish = canUnpublish && ["UPCOMING", "OPEN"].includes(row.phase)
    ? `<button class="button secondary small" type="button" data-action="unpublish" data-id="${escapeHtml(row.auctionId)}">撤销发布</button>`
    : "";
  return `
    <article class="auction-card">
      <figure class="card-figure">${propertyImage(row.imageUrl)}${status(row.phase)}</figure>
      <div class="card-body">
        <h3>${escapeHtml(row.title)}</h3>
        <p class="card-meta">${row.community ? escapeHtml(row.community) + " · " : ""}${escapeHtml(row.layout)} · ${escapeHtml(row.area)} ㎡</p>
        <p class="card-time">开拍 ${time(row.startAt)} · 截止 ${time(row.endAt)}</p>
        <div class="card-footer">
          <div><span>${row.currentPrice == null ? "起拍价" : "当前价"}</span><strong class="price">${money(row.currentPrice ?? row.startPrice)}</strong></div>
          <div class="row-actions">
            ${unpublish}
            <button class="button small" type="button" data-action="detail" data-id="${escapeHtml(row.auctionId)}">查看场次</button>
          </div>
        </div>
      </div>
    </article>
  `;
}

function listingCard(row, role) {
  const actions = role === "REVIEWER"
    ? `<button class="button secondary small" type="button" data-action="reject" data-id="${escapeHtml(row.auctionId)}">驳回</button>
       <button class="button small" type="button" data-action="approve" data-id="${escapeHtml(row.auctionId)}">通过</button>`
    : row.status === "REJECTED"
      ? `<button class="button small" type="button" data-action="edit" data-id="${escapeHtml(row.auctionId)}">修改重提</button>`
      : "";
  return `
    <article class="listing-card">
      ${propertyImage(row.imageUrl)}
      <div>
        <h3>${escapeHtml(row.title)}</h3>
        <p class="card-meta">${row.community ? escapeHtml(row.community) + " · " : ""}${escapeHtml(row.address)} · ${escapeHtml(row.layout)} · ${escapeHtml(row.area)} ㎡</p>
        <p class="card-meta">起拍 ${money(row.startPrice)} · 每步 ${money(row.step)} · 开拍 ${time(row.startAt)} · 截止 ${time(row.endAt)}</p>
        ${row.rejectReason ? `<p class="review-note">驳回原因：${escapeHtml(row.rejectReason)}</p>` : ""}
        ${row.result ? `<p class="result-note">${escapeHtml(resultText(row.result))}</p>` : ""}
      </div>
      <div class="row-actions">${status(row.phase ?? row.status)}${actions}</div>
    </article>
  `;
}

function showDashboard(tab = "work", initialFilters = {}, initialMessage = "") {
  const view = beginView();
  const role = profile.role;
  const catalog = role === "BIDDER" || tab === "published";
  const page = tab === "published" ? publishedPage : roles[role];
  let filters = initialFilters;
  let rows = [];
  let requestVersion = 0;
  renderAccount();
  app.innerHTML = `
    <div class="workspace-head">
      <h1>${page.title}</h1>
      <div class="head-actions">
        <button class="button secondary" type="button" data-refresh>刷新</button>
        ${role === "SELLER" && !catalog ? '<button class="button" type="button" data-create>发布房源</button>' : ""}
      </div>
    </div>
    ${role !== "BIDDER" ? `
      <nav class="view-nav" aria-label="房源列表">
        <button class="button ${catalog ? "secondary" : "quiet"}" type="button" data-tab="work"${catalog ? "" : ' aria-current="page"'}>${roles[role].title}</button>
        <button class="button ${catalog ? "quiet" : "secondary"}" type="button" data-tab="published"${catalog ? ' aria-current="page"' : ""}>已发布房源</button>
      </nav>
    ` : ""}
    <form class="search-form" role="search">
      ${searchFields.map(([name, label]) => `
        <label class="field">${label}
          <input name="${name}" ${name.endsWith("Area") ? 'type="number" min="0" step="any"' : 'type="search"'}>
        </label>
      `).join("")}
      <div class="search-actions">
        <button class="button" type="submit">搜索</button>
        <button class="button secondary" type="button" data-clear-search>清除</button>
      </div>
    </form>
    <div class="section-bar"><h2 id="row-count" aria-live="polite"></h2></div>
    <div id="dashboard-items"><div class="empty"><p>正在读取数据…</p></div></div>
    <p id="page-message" class="notice page-notice" role="status" hidden></p>
  `;

  const refresh = app.querySelector("[data-refresh]");
  const content = app.querySelector("#dashboard-items");
  const count = app.querySelector("#row-count");
  const messageBox = app.querySelector("#page-message");
  const searchForm = app.querySelector(".search-form");
  const clearSearch = searchForm.querySelector("[data-clear-search]");
  for (const [name, value] of Object.entries(filters)) searchForm.elements[name].value = value;
  notice(messageBox, initialMessage);

  async function reload() {
    const request = ++requestVersion;
    const query = new URLSearchParams(filters).toString();
    refresh.disabled = true;
    try {
      const result = await api(page.path + (query ? "?" + query : ""));
      if (view !== activeView || request !== requestVersion) return;
      rows = result;
      count.textContent = `共 ${rows.length} ${catalog ? "场" : "套"}`;
      if (rows.length) {
        const cards = rows.map((row) => catalog ? auctionCard(row, role === "REVIEWER") : listingCard(row, role)).join("");
        content.innerHTML = `<div class="${catalog ? "content-grid" : "listing-list"}">${cards}</div>`;
        useImageFallback(content);
      } else {
        content.innerHTML = `<div class="empty"><p>${query ? "没有符合条件的房源。" : page.empty}</p></div>`;
      }
    } catch (error) {
      if (request !== requestVersion) return;
      if (view === activeView && rows.length === 0) {
        content.innerHTML = '<div class="empty"><p>暂时无法读取数据。</p></div>';
      }
      report(error, messageBox, view);
    } finally {
      if (request === requestVersion) refresh.disabled = false;
    }
  }

  function refreshAfter(message) {
    if (view !== activeView) return;
    notice(messageBox, message);
    void reload();
  }

  refresh.addEventListener("click", () => {
    notice(messageBox, "");
    void reload();
  });
  searchForm.addEventListener("submit", (event) => {
    event.preventDefault();
    filters = Object.fromEntries(Array.from(new FormData(searchForm), ([name, value]) => [name, value.trim()])
      .filter(([, value]) => value));
    notice(messageBox, "");
    void reload();
  });
  clearSearch.addEventListener("click", () => {
    searchForm.reset();
    searchForm.requestSubmit();
    searchForm.elements.title.focus();
  });
  for (const link of app.querySelectorAll("[data-tab]")) {
    link.addEventListener("click", () => {
      if (link.dataset.tab !== tab) showDashboard(link.dataset.tab, filters);
    });
  }
  app.querySelector("[data-create]")?.addEventListener("click", () => openListingForm(null, refreshAfter, view));

  content.addEventListener("click", async (event) => {
    const button = event.target.closest("[data-action]");
    if (!button) return;
    const row = rows.find((item) => String(item.auctionId) === button.dataset.id);
    if (!row) return;
    switch (button.dataset.action) {
      case "detail":
        showAuction(row.auctionId, (message) => showDashboard(tab, filters, message));
        break;
      case "unpublish":
        openUnpublishForm(row, refreshAfter, view);
        break;
      case "edit":
        openListingForm(row, refreshAfter, view);
        break;
      case "reject":
        openRejectForm(row, refreshAfter, view);
        break;
      case "approve":
        button.disabled = true;
        try {
          await api(`/api/reviews/${row.auctionId}`, { method: "POST", body: { decision: "APPROVE" } });
          refreshAfter("已通过审核并上架。");
        } catch (error) {
          report(error, messageBox, view);
        } finally {
          button.disabled = false;
        }
        break;
    }
  });

  void reload();
}

function openDialog(title, fields, submitLabel, danger = false) {
  const dialog = document.createElement("dialog");
  dialog.setAttribute("aria-labelledby", "dialog-title");
  dialog.innerHTML = `
    <form>
      <div class="dialog-head"><h2 id="dialog-title">${title}</h2></div>
      ${fields}
      <p class="notice" role="status" hidden></p>
      <div class="dialog-actions">
        <button class="button secondary" type="button" data-cancel>取消</button>
        <button class="button${danger ? " danger" : ""}" type="submit">${submitLabel}</button>
      </div>
    </form>
  `;
  app.append(dialog);
  dialog.querySelector("[data-cancel]").addEventListener("click", () => dialog.close());
  dialog.addEventListener("close", () => dialog.remove());
  dialog.showModal();
  return dialog;
}

function toBeijingInput(value) {
  return new Date(new Date(value).getTime() + 8 * 60 * 60 * 1000).toISOString().slice(0, 19);
}

function toApiTime(value) {
  return (value.length === 16 ? value + ":00" : value) + "+08:00";
}

function openListingForm(row, onSaved, view) {
  const dialog = openDialog(row ? "修改并重新送审" : "发布房源", `
    <div class="form-grid">
      <label class="field">房源标题<input name="title" maxlength="255" required></label>
      <label class="field">小区（选填）<input name="community" maxlength="128"></label>
      <label class="field full">详细地址<input name="address" maxlength="512" required></label>
      <label class="field">户型<input name="layout" maxlength="128" placeholder="如 三室两厅" required></label>
      <label class="field">建筑面积（㎡）<input name="area" type="number" min="0" step="any" required></label>
      <label class="field">起拍价（元）<input name="startPrice" type="number" min="1" step="1" required></label>
      <label class="field">加价步长（元）<input name="step" type="number" min="1" step="1" required></label>
      <label class="field">开拍时间（北京时间）<input name="startAt" type="datetime-local" step="1" required></label>
      <label class="field">截止时间（北京时间）<input name="endAt" type="datetime-local" step="1" required></label>
      <label class="field full">图片地址（选填）<input name="imageUrl" maxlength="2048" placeholder="https://… 或 /images/…"></label>
    </div>
  `, "提交审核");
  const form = dialog.querySelector("form");
  const now = Date.now();
  const values = row ?? { startPrice: 1_000_000, step: 10_000, startAt: now + 300_000, endAt: now + 900_000 };
  for (const name of ["title", "community", "address", "layout", "area", "startPrice", "step", "imageUrl"]) {
    form.elements[name].value = values[name] ?? "";
  }
  form.elements.startAt.value = toBeijingInput(values.startAt);
  form.elements.endAt.value = toBeijingInput(values.endAt);

  form.addEventListener("submit", (event) => {
    event.preventDefault();
    const fields = new FormData(form);
    void submitDialog(dialog, view, async () => {
      const body = {
        title: fields.get("title").trim(),
        community: fields.get("community").trim() || null,
        address: fields.get("address").trim(),
        layout: fields.get("layout").trim(),
        area: Number(fields.get("area")),
        imageUrl: fields.get("imageUrl").trim() || null,
        startPrice: Number(fields.get("startPrice")),
        step: Number(fields.get("step")),
        startAt: toApiTime(fields.get("startAt")),
        endAt: toApiTime(fields.get("endAt")),
      };
      if (!body.title || !body.address || !body.layout) throw new Error("请填写标题、地址和户型。");
      if (!Number.isFinite(body.area) || body.area <= 0) throw new Error("建筑面积须大于 0。");
      if (![body.startPrice, body.step].every((value) => Number.isSafeInteger(value) && value > 0)) {
        throw new Error("起拍价和加价步长须为有效的正整数。");
      }
      await api(row ? `/api/seller/listings/${row.listingId}` : "/api/seller/listings", {
        method: row ? "PUT" : "POST",
        body,
      });
      onSaved(row ? "已修改并重新送审。" : "房源已提交审核。");
    });
  });
}

function openRejectForm(row, onSaved, view) {
  const dialog = openDialog("驳回房源", `
    <label class="field">驳回原因<textarea name="reason" required maxlength="1000" rows="4"></textarea></label>
  `, "确认驳回", true);
  const form = dialog.querySelector("form");
  form.addEventListener("submit", (event) => {
    event.preventDefault();
    void submitDialog(dialog, view, async () => {
      const reason = form.elements.reason.value.trim();
      if (!reason) throw new Error("请填写驳回原因。");
      await api(`/api/reviews/${row.auctionId}`, { method: "POST", body: { decision: "REJECT", reason } });
      onSaved("已驳回，卖方可以修改后重提。");
    });
  });
}

function openUnpublishForm(row, onSaved, view) {
  const dialog = openDialog("撤销发布", `
    <p>确认撤销「${escapeHtml(row.title)}」？场次将从已发布列表移除，已提交的出价记录会保留。</p>
  `, "确认撤销", true);
  dialog.querySelector("form").addEventListener("submit", (event) => {
    event.preventDefault();
    void submitDialog(dialog, view, async () => {
      await api(`/api/reviews/${row.auctionId}/unpublish`, { method: "POST" });
      onSaved("已撤销发布。");
    });
  });
}

async function submitDialog(dialog, view, save) {
  const button = dialog.querySelector('[type="submit"]');
  const messageBox = dialog.querySelector(".notice");
  if (button.disabled) return;
  button.disabled = true;
  notice(messageBox, "");
  try {
    await save();
    dialog.close();
  } catch (error) {
    report(error, messageBox, view);
  } finally {
    button.disabled = false;
  }
}

function detailFacts(row) {
  return `<dl class="detail-facts">
    <div><dt>建筑面积</dt><dd>${escapeHtml(row.area)} ㎡</dd></div>
    <div><dt>户型</dt><dd>${escapeHtml(row.layout)}</dd></div>
    <div><dt>开拍时间</dt><dd>${time(row.startAt)}</dd></div>
    <div><dt>截止时间</dt><dd>${time(row.endAt)}</dd></div>
  </dl>`;
}

function bidHistory(history) {
  if (!history.length) return '<p class="muted">暂无有效出价。</p>';
  return `
    <div class="history-scroll">
      <table>
        <thead><tr><th scope="col">竞买人</th><th scope="col">时间（北京时间）</th><th scope="col">报价</th></tr></thead>
        <tbody>${history.map((bid) => `
          <tr><td>${escapeHtml(bid.bidder.displayName)}</td><td>${time(bid.acceptedAt)}</td><td class="price">${money(bid.amount)}</td></tr>
        `).join("")}</tbody>
      </table>
    </div>
  `;
}

function marketNote(row, alreadyLeading, canBid) {
  if (row.result) return resultText(row.result);
  if (row.phase === "UPCOMING") return "本场尚未开始，开拍后可以报价。";
  if (row.phase === "CLOSING") return "报价已截止，等待落槌。";
  if (!canBid) return "本场竞拍中，出价仅限竞买人。";
  if (alreadyLeading) return "你当前领先，请等待其他竞买人出价。";
  if (!Number.isSafeInteger(row.minNextPrice)) return "最低可报价超出网页支持的整数范围。";
  return "最低可报 " + money(row.minNextPrice) + "，每步 " + money(row.step) + "。";
}

function showAuction(auctionId, onBack) {
  const view = beginView();
  const path = `/api/auctions/${auctionId}`;
  const userId = profile.userId;
  const canBid = profile.role === "BIDDER";
  let detail;
  let loading = false;
  app.innerHTML = `
    <div class="detail-toolbar">
      <button class="button text" type="button" data-back>返回场次</button>
      <button class="button secondary small" type="button" data-refresh>刷新</button>
    </div>
    <p id="detail-message" class="notice" role="status" hidden></p>
    <div class="detail-grid">
      <section class="panel detail-overview" id="detail-overview"><div class="panel-body"><p>正在读取场次…</p></div></section>
      <section class="panel panel-body">
        <h2>竞拍行情</h2>
        <div id="market"></div>
        ${canBid ? `<form class="bid-form" hidden>
          <label class="field">出价金额（元）<input name="amount" type="number" step="1" min="1" required></label>
          <button class="button" type="submit">提交出价</button>
        </form>` : ""}
      </section>
    </div>
    <section class="panel panel-body history-panel">
      <h2>有效出价</h2>
      <div id="bid-history"><p class="muted">正在读取历史…</p></div>
    </section>
  `;
  const overview = app.querySelector("#detail-overview");
  const market = app.querySelector("#market");
  const historyPanel = app.querySelector("#bid-history");
  const messageBox = app.querySelector("#detail-message");
  const bidForm = app.querySelector(".bid-form");
  const amount = bidForm?.elements.amount;
  const submit = bidForm?.querySelector("button");

  async function refresh(showError = false) {
    if (loading) return;
    loading = true;
    try {
      const [row, history] = await Promise.all([api(path), api(path + "/bids")]);
      if (view !== activeView) return;
      if (!detail) {
        overview.innerHTML = `
          ${propertyImage(row.imageUrl, "detail-cover")}
          <div class="panel-body"><div data-state></div>
            <h1>${escapeHtml(row.title)}</h1><p>${row.community ? escapeHtml(row.community) + " · " : ""}${escapeHtml(row.address)}</p>${detailFacts(row)}
          </div>
        `;
        useImageFallback(overview);
      }
      detail = row;
      overview.querySelector("[data-state]").innerHTML = status(row.phase);
      const leading = row.leader?.userId === userId;
      market.innerHTML = `
        <div class="market-price price">${money(row.currentPrice ?? row.startPrice)}</div>
        <p class="market-price-label">${row.currentPrice == null ? "起拍价" : "当前价"}
          ${row.leader ? " · 领先 " + escapeHtml(row.leader.displayName) : ""}</p>
        <p class="market-note${row.result ? " terminal" : ""}">${escapeHtml(marketNote(row, leading, canBid))}</p>
      `;
      if (bidForm) {
        bidForm.hidden = row.phase !== "OPEN" || leading || !Number.isSafeInteger(row.minNextPrice);
        if (!bidForm.hidden) {
          amount.min = row.minNextPrice;
          amount.placeholder = "最低 " + numberFormat.format(row.minNextPrice);
        }
      }
      historyPanel.innerHTML = bidHistory(history);
    } catch (error) {
      if (view === activeView && error.status === 404) {
        onBack("该场次已不可查看。");
        return;
      }
      if (showError || error.status === 401) report(error, messageBox, view);
    } finally {
      loading = false;
    }
  }

  app.querySelector("[data-back]").addEventListener("click", () => onBack());
  app.querySelector("[data-refresh]").addEventListener("click", () => void refresh(true));
  bidForm?.addEventListener("submit", async (event) => {
    event.preventDefault();
    if (submit.disabled) return;
    const value = Number(amount.value);
    if (!Number.isSafeInteger(value) || value <= 0) {
      notice(messageBox, "出价须为有效的正整数。", true);
      return;
    }
    submit.disabled = true;
    notice(messageBox, "");
    try {
      const receipt = await api(path + "/bids", { method: "POST", body: { amount: value } });
      if (view !== activeView) return;
      amount.value = "";
      notice(messageBox, `报价已生效，金额 ${money(receipt.amount)}。`);
      void refresh(true);
    } catch (error) {
      report(error, messageBox, view);
      if (view === activeView) void refresh();
    } finally {
      submit.disabled = false;
    }
  });

  void refresh(true);
  detailPoll = setInterval(() => {
    if (!document.hidden) void refresh();
  }, 3_000);
}

if (profile) showDashboard();
else showLogin();
