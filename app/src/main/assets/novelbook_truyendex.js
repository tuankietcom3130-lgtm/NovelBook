// MangaDex assigns a server and an optional token to each chapter.
function execute(chapterId) {
    const path = "/at-home/server/" + chapterId;
    const options = { headers: { "Accept": "application/json" }, queries: { forcePort443: "true" } };
    const direct = fetch("https://api.mangadex.org" + path, options);
    if (direct.status === 403 || direct.status === 429) {
        return Response.error("MangaDex trả HTTP " + direct.status + ".");
    }
    let result;
    if (direct.ok) {
        const text = direct.text();
        try {
            result = JSON.parse(text);
        } catch (_) {
            if (/cf-chl|captcha|challenge-platform/i.test(text)) {
                return Response.error("MangaDex yêu cầu xác minh kết nối.");
            }
        }
    }
    if (!result && (direct.ok || direct.status >= 500)) {
        // This is the backup API already configured in the published TruyenDex extension.
        const backup = fetch("https://api-proxy.truyendex.cc/mangadex" + path, options);
        if (!backup.ok) return Response.error("API dự phòng TruyenDex trả HTTP " + backup.status + ".");
        result = backup.json();
    }
    if (!result) return Response.error("Không lấy được máy chủ ảnh MangaDex (HTTP " + direct.status + ").");
    const chapter = result.chapter;
    const base = typeof result.baseUrl === "string" ? result.baseUrl.replace(/\/+$/, "") : "";
    if (result.result !== "ok" || !chapter || !chapter.hash || !base.startsWith("https://")) {
        return Response.error("MangaDex không trả địa chỉ ảnh chương hợp lệ.");
    }
    const data = Array.isArray(chapter.data) ? chapter.data : [];
    const saver = Array.isArray(chapter.dataSaver) ? chapter.dataSaver : [];
    const samePageCount = data.length === saver.length;
    const useSaver = saver.length > 0 && (data.length === 0 || samePageCount);
    const pages = useSaver ? saver : data;
    if (!pages.length) return Response.error("Chương không có ảnh.");
    const imageUrl = (mode, file) => base + "/" + mode + "/" + chapter.hash + "/" + encodeURIComponent(file);
    return Response.success(pages.map((file, index) => ({
        link: imageUrl(useSaver ? "data-saver" : "data", file),
        fallback: useSaver && samePageCount ? [imageUrl("data", data[index])] : [],
        referrerpolicy: "no-referrer"
    })));
}
