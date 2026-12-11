// Selectors from U Mê Truyện's public site after its move from umetruyenz.org.
const ume = "https://umetruyen.io";

function umeUrl(input) {
    const path = String(input || "").replace(/^(?:https?:)?\/\/[^/]+/i, "").replace(/^\/genre\//, "/the-loai/");
    if (/\.html(?:[?#]|$)/i.test(path) && !path.startsWith("/truyen/")) {
        return ume + "/truyen/" + path.replace(/^\//, "").replace(/\.html(?=\?|#|$)/i, "");
    }
    return ume + (path.startsWith("/") ? path : "/" + path);
}

function umeGet(url, queries) {
    const result = fetch(url, { queries: queries || {} });
    if (!result.ok) throw new Error("U Mê Truyện trả HTTP " + result.status + ".");
    return result.html();
}

function umeCards(doc, page) {
    const books = [];
    doc.select(".story-card").forEach(card => {
        const anchor = card.select("a[href*='/truyen/']").first();
        const href = anchor.attr("href");
        const img = card.select("img").first();
        const name = card.select("h3, h4, .story-title").first().text() || img.attr("alt") || anchor.text();
        if (href && name) books.push({name, link: umeUrl(href), cover: img.attr("data-src") || img.attr("src"), host: ume});
    });
    const nextPage = String(Number(page || 1) + 1);
    let more = false;
    doc.select("a[href]").forEach(a => {
        if (a.text().trim() === nextPage && /[?&]page=/.test(a.attr("href"))) more = true;
    });
    return Response.success(books, more ? nextPage : null);
}

function umeHome() {
    return Response.success([{title: "Danh sách truyện", input: "/danh-sach", script: "gen.js"}]);
}
function umeBrowse(input, page) { return umeCards(umeGet(umeUrl(input), {page: page || "1"}), page); }
function umeSearch(keyword, page) { return umeCards(umeGet(ume + "/tim-kiem", {keyword, page: page || "1"}), page); }
function umeGenre() {
    const items = [];
    const seen = new Set();
    umeGet(ume + "/the-loai").select("a[href*='/the-loai/']").forEach(a => {
        const input = umeUrl(a.attr("href"));
        const title = a.text().trim();
        if (!title || seen.has(input)) return;
        seen.add(input);
        items.push({title, input, script: "gen.js"});
    });
    return Response.success(items);
}
function umeDetail(input) {
    const url = umeUrl(input);
    const doc = umeGet(url);
    const img = doc.select(".story-cover-box img").first();
    return Response.success({
        name: doc.select("h1").first().text(),
        cover: img.attr("data-src") || img.attr("src"),
        url, host: ume
    });
}
function umeToc(input) {
    const url = umeUrl(input);
    const prefix = url.split(/[?#]/)[0].replace(/\/$/, "") + "/chap-";
    const chapters = new Map();
    umeGet(url).select("a[href]").forEach(a => {
        const link = umeUrl(a.attr("href")).split(/[?#]/)[0];
        const number = link.startsWith(prefix) ? Number(link.substring(prefix.length)) : NaN;
        if (Number.isFinite(number) && !chapters.has(link)) chapters.set(link, {name: "Chap " + number, url: link, number});
    });
    return Response.success(Array.from(chapters.values()).sort((a,b) => a.number - b.number));
}
function umeChapter(input) {
    const images = [];
    umeGet(umeUrl(input)).select("img.chapter-image").forEach(img => {
        const link = img.attr("data-src") || img.attr("src");
        if (link) images.push(link);
    });
    return images.length ? Response.success(images) : Response.error("U Mê Truyện không trả ảnh chương.");
}
