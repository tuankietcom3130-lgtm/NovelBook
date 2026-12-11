function execute(input) {
    const chapter = /\/chapters\/(\d+)/.exec(input);
    if (!chapter) return Response.error("Địa chỉ chương Cứu Truyện không hợp lệ.");
    const host = /^https:\/\/(?:www\.)?(cuutruyen\.net|hetcuutruyen\.net)(?=\/|$)/i.exec(input);
    const base = host ? "https://" + host[1].toLowerCase() : "https://cuutruyen.net";
    const response = fetch(base + "/api/v2/chapters/" + chapter[1], { headers: { "Accept": "application/json" } });
    if (!response.ok) return Response.error("Cứu Truyện trả HTTP " + response.status + ".");
    const data = response.json().data;
    if (!data || !Array.isArray(data.pages)) return Response.error("Cứu Truyện không trả danh sách ảnh.");
    if (data.pages.some(page => page.drm_data)) {
        return Response.error("Chương dùng trình đọc ảnh của Cứu Truyện. Hãy mở trang nguồn để đọc chương này.");
    }
    const pages = data.pages.map(page => page.image_url || page.image_path).filter(Boolean);
    return pages.length ? Response.success(pages) : Response.error("Cứu Truyện không có ảnh cho chương này.");
}
