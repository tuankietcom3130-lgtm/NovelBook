// MangaDex assigns a server and an optional token to each chapter.
function execute(chapterId) {
    const url = "https://api.mangadex.org/at-home/server/" + chapterId;
    const response = fetch(url, { queries: { forcePort443: "true" } });
    if (!response.ok) return Response.error("Không lấy được máy chủ ảnh MangaDex (HTTP " + response.status + ").");
    const result = response.json();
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
