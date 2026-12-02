import { createReadStream } from "node:fs";
import { stat } from "node:fs/promises";
import { createServer, request as httpRequest } from "node:http";
import { request as httpsRequest } from "node:https";
import { extname, resolve, sep } from "node:path";
import { fileURLToPath } from "node:url";

const port = Number(process.env.PORT ?? 8052);
const host = process.env.HOST ?? "127.0.0.1";
const backend = new URL(process.env.BACKEND_URL ?? "http://127.0.0.1:8051");
const staticDirectory = fileURLToPath(new URL("./dist", import.meta.url));

if (!["http:", "https:"].includes(backend.protocol) || backend.pathname !== "/" ||
    backend.username || backend.password || backend.search || backend.hash) {
  throw new Error("BACKEND_URL must be an HTTP or HTTPS origin");
}

const contentTypes = {
  ".html": "text/html; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".png": "image/png",
};

function headersForProxy(headers) {
  const forwarded = { ...headers };
  for (const name of [
    "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
    "proxy-connection", "te", "trailer", "transfer-encoding", "upgrade",
  ]) {
    delete forwarded[name];
  }
  return forwarded;
}

function proxy(request, response, url) {
  const headers = headersForProxy(request.headers);
  delete headers.host;
  const send = backend.protocol === "https:" ? httpsRequest : httpRequest;
  const upstream = send(backend, {
    method: request.method,
    path: url.pathname + url.search,
    headers,
  }, (reply) => {
    response.writeHead(reply.statusCode, headersForProxy(reply.headers));
    reply.on("error", () => response.destroy());
    reply.pipe(response);
  });

  upstream.setTimeout(15_000, () => upstream.destroy(new Error("Backend timeout")));
  upstream.on("error", () => {
    if (response.headersSent) {
      response.destroy();
      return;
    }
    response.writeHead(502, { "Content-Type": "application/json; charset=utf-8" });
    response.end(JSON.stringify({
      code: "BACKEND_UNAVAILABLE",
      message: "暂时无法连接后端，请确认后端服务已启动。",
    }));
  });
  request.on("aborted", () => upstream.destroy());
  request.pipe(upstream);
}

const server = createServer(async (request, response) => {
  let url;
  try {
    url = new URL(request.url, "http://localhost");
  } catch {
    response.writeHead(400).end();
    return;
  }

  if (url.pathname.startsWith("/api/")) {
    proxy(request, response, url);
    return;
  }

  if (request.method === "POST" && url.pathname === "/session/clear") {
    response.writeHead(204, {
      "Set-Cookie": "JSESSIONID=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax",
      "Cache-Control": "no-store",
    }).end();
    return;
  }

  if (request.method !== "GET" && request.method !== "HEAD") {
    response.writeHead(405, { Allow: "GET, HEAD" }).end();
    return;
  }

  try {
    const pathname = decodeURIComponent(url.pathname);
    const file = resolve(staticDirectory, pathname === "/" ? "index.html" : "." + pathname);
    const type = contentTypes[extname(file)];
    if (!file.startsWith(staticDirectory + sep) || !type || !(await stat(file)).isFile()) {
      response.writeHead(404).end();
      return;
    }
    response.writeHead(200, {
      "Content-Type": type,
      "Cache-Control": pathname.startsWith("/assets/") ? "public, max-age=3600" : "no-cache",
      "X-Content-Type-Options": "nosniff",
    });
    if (request.method === "HEAD") {
      response.end();
    } else {
      const content = createReadStream(file);
      content.on("error", () => response.destroy());
      content.pipe(response);
    }
  } catch {
    response.writeHead(404).end();
  }
});

server.listen(port, host, () => {
  console.log(`前端 http://${host}:${port}  →  后端 ${backend.origin}`);
});
