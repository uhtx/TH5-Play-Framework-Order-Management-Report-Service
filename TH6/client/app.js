const API = {
  auth: "http://localhost:9000",
  product: "http://localhost:9001",
  order: "http://localhost:9002",
  report: "http://localhost:9003"
};
const cart = new Map();
let token = "";

async function api(base, path, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (token) headers.Authorization = "Bearer " + token;
  const response = await fetch(base + path, { ...options, headers });
  const text = await response.text();
  let data = {};
  try { data = text ? JSON.parse(text) : {}; } catch (_) { data = { message: text }; }
  if (!response.ok) throw new Error(data.message || "Lỗi HTTP " + response.status);
  return data;
}

function showMessage(element, text, success = false) {
  element.innerHTML = `<div class="message ${success ? "success" : "error"}">${text}</div>`;
}

async function ensureToken() {
  if (token) return;
  const login = await api(API.auth, "/login", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ userName: "student", password: "123456" })
  });
  token = login.token;
}

async function loadProducts() {
  const box = document.getElementById("product-list");
  try {
    await ensureToken();
    const products = await api(API.product, "/products");
    box.innerHTML = products.length ? "" : "<p>Chưa có sản phẩm.</p>";
    products.forEach(p => {
      const card = document.createElement("div");
      card.className = "card";
      card.innerHTML = `<h3>${p.name}</h3><p>Giá: ${Number(p.price).toLocaleString("vi-VN")} VND</p><p>Tồn kho: ${p.quantity}</p>`;
      const button = document.createElement("button");
      button.textContent = "Thêm vào giỏ";
      button.disabled = p.quantity <= 0;
      button.onclick = () => addToCart(p);
      card.appendChild(button);
      box.appendChild(card);
    });
  } catch (e) { showMessage(box, e.message); }
}

function addToCart(product) {
  const current = cart.get(product.id);
  cart.set(product.id, {
    ...product,
    quantityStock: product.quantity,
    quantity: current ? current.quantity + 1 : 1
  });
  renderCart();
}

function renderCart() {
  const box = document.getElementById("cart-items");
  box.innerHTML = "";
  if (!cart.size) { box.innerHTML = "<p>Giỏ hàng đang trống.</p>"; return; }
  let total = 0;
  cart.forEach(p => {
    total += Number(p.price) * p.quantity;
    const row = document.createElement("div");
    row.className = "cart-row";
    row.innerHTML = `<div><strong>${p.name}</strong><br>${Number(p.price).toLocaleString("vi-VN")} VND</div>`;
    const qty = document.createElement("input");
    qty.type = "number";
    qty.min = "1";
    qty.max = String(p.quantityStock);
    qty.value = p.quantity;
    qty.onchange = () => {
      p.quantity = Math.max(1, Math.min(p.quantityStock, Number(qty.value) || 1));
      renderCart();
    };
    row.appendChild(qty);
    box.appendChild(row);
  });
  box.insertAdjacentHTML("beforeend", `<p><strong>Tổng: ${total.toLocaleString("vi-VN")} VND</strong></p>`);
}

async function checkout() {
  const result = document.getElementById("checkout-result");
  if (!cart.size) return showMessage(result, "Giỏ hàng đang trống.");
  const name = document.getElementById("customer-name").value.trim();
  const email = document.getElementById("customer-email").value.trim();
  if (!name) return showMessage(result, "Vui lòng nhập tên khách hàng.");
  try {
    await ensureToken();
    const items = [...cart.values()].map(p => ({
      product_id: p.id,
      quantity: p.quantity,
      unit_price: p.price
    }));
    const order = await api(API.order, "/orders", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ customer_name: name, customer_email: email || null, items })
    });
    showMessage(result, `Tạo đơn thành công: mã ${order.id}, tổng ${Number(order.total_amount).toLocaleString("vi-VN")} VND, trạng thái ${order.status}.`, true);
    cart.clear();
    renderCart();
    await loadProducts();
  } catch (e) { showMessage(result, e.message); }
}

async function loadOrders() {
  const box = document.getElementById("order-list");
  try {
    await ensureToken();
    const orders = await api(API.order, "/orders");
    box.innerHTML = "";
    if (!orders.length) { box.innerHTML = "<p>Chưa có đơn hàng.</p>"; return; }
    for (const order of orders) {
      const card = document.createElement("div");
      card.className = "card";
      card.innerHTML = `<strong>#${order.id}</strong> - ${order.customer_name} - ${Number(order.total_amount).toLocaleString("vi-VN")} VND - <b>${order.status}</b>`;
      if (order.status === "pending") {
        const button = document.createElement("button");
        button.textContent = "Hoàn tất";
        button.onclick = async () => {
          try {
            await api(API.order, "/orders/" + order.id, { method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ status: "completed" }) });
            loadOrders();
          } catch (e) { showMessage(card, e.message); }
        };
        card.appendChild(button);
      }
      box.appendChild(card);
    }
  } catch (e) { showMessage(box, e.message); }
}

async function loadReports() {
  try {
    await ensureToken();
    const summary = await api(API.report, "/reports/summary");
    document.getElementById("report-summary").innerHTML =
      `<div class="card">Tổng tồn: ${summary.total_stock} | Đã bán: ${summary.total_sold} | Doanh thu: ${Number(summary.revenue).toLocaleString("vi-VN")} VND | Chi phí: ${Number(summary.cost).toLocaleString("vi-VN")} VND | Lợi nhuận: ${Number(summary.profit).toLocaleString("vi-VN")} VND</div>`;
    const products = await api(API.report, "/reports/products");
    document.getElementById("product-reports").innerHTML = table(products, ["product_id", "product_name", "stock_quantity", "sold_quantity", "revenue", "cost", "profit"]);
    const orders = await api(API.report, "/reports/orders");
    document.getElementById("order-reports").innerHTML = table(orders, ["order_id", "customer_name", "total_amount", "status"]);
  } catch (e) { showMessage(document.getElementById("report-summary"), e.message); }
}

function table(rows, keys) {
  if (!rows.length) return "<p>Danh sách trống.</p>";
  return `<table><thead><tr>${keys.map(k => `<th>${k}</th>`).join("")}</tr></thead><tbody>${rows.map(r => `<tr>${keys.map(k => `<td>${r[k] ?? ""}</td>`).join("")}</tr>`).join("")}</tbody></table>`;
}

document.querySelectorAll("nav button").forEach(button => button.onclick = () => {
  document.querySelectorAll(".view").forEach(v => v.hidden = true);
  document.getElementById(button.dataset.view).hidden = false;
});
document.getElementById("checkout").onclick = checkout;
document.getElementById("load-orders").onclick = loadOrders;
document.getElementById("sync-reports").onclick = async () => {
  try { await ensureToken(); await api(API.report, "/reports/sync", { method: "POST" }); await loadReports(); }
  catch (e) { showMessage(document.getElementById("report-summary"), e.message); }
};
loadProducts();
