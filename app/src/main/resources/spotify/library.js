// Read only the playlist and track labels rendered by the Spotify Web Player.
// Called for the collection the user opened, once per viewport of its virtual list.
(request, mode) => {
    if (location.origin !== "https://open.spotify.com") return
    const send = (state, rows = [], end = false) => window.utaloomLibrary({
        request: JSON.stringify({ request, state, rows, end })
    })
    const one = (root, selector) => root && root.querySelector(selector)
    const all = (root, selector) => root ? [...root.querySelectorAll(selector)] : []
    const text = node => (node?.innerText || node?.textContent || "").trim().slice(0, 512)
    const linkId = (link, type) => {
        if (!link || link.origin !== location.origin) return null
        const parts = link.pathname.split("/")
        const id = parts[parts.indexOf(type) + 1]
        return /^[0-9A-Za-z]{22}$/.test(id) ? id : null
    }
    const main = one(document, "main, [role=main]")
    const guest = one(document, '[data-testid="login-button"],[data-testid="topbar-login-button"],a[href*="accounts.spotify.com/login"]')
    if (guest) return send("guest")
    const signedIn = one(document, '[data-testid="user-widget-link"],[data-testid="user-widget-avatar"],[data-testid="user-widget"],a[href$="/collection/tracks"]')
    if (!main) return send("loading")

    const list = mode === "playlists"
    const sidebar = one(document, '[data-testid="rootlist-container"],[data-testid="library-nav"],#Desktop_LeftSidebar_Id') ||
        one(document, 'nav a[href*="/playlist/"], aside a[href*="/playlist/"]')?.closest("nav, aside")
    const grid = one(main, '[data-testid="tracklist-row"]')?.closest('[data-testid="playlist-tracklist"],[data-testid="tracklist"],[role="grid"]')
    const mainLists = /\/collection\/playlists\/?$/.test(location.pathname) && one(main, 'a[href*="/playlist/"]')
    const root = list ? (mainLists ? main : sidebar) : (grid || main)
    if (!root) return send("loading")
    const nodes = all(root, list ? 'a[href*="/playlist/"]' : '[data-testid="tracklist-row"]')
    const rows = []
    for (const node of nodes) {
        const link = list ? node : one(node, 'a[href*="/track/"]')
        const id = linkId(link, list ? "playlist" : "track")
        if (!id) continue
        const row = list ? (node.closest('[role="listitem"],li,[data-testid="listRow"],[data-testid="card-container"],[role="row"]') || node.parentElement) : node
        const name = list ? (text(one(row, '[data-testid="listrow-title"],[data-testid="card-title"],p')) || text(link).split("\n")[0] || link.getAttribute("aria-label"))
            : (text(link) || text(one(row, '[data-testid="internal-track-link"],[dir="auto"]')))
        if (!name) continue
        const artist = list ? text(one(row, '[data-testid="listrow-subtitle"],[data-testid="card-subtitle"]')) :
            [...new Set(all(row, 'a[href*="/artist/"]').map(text).filter(Boolean))].join(", ")
        const time = list ? null : text(row).match(/(?:^|\s)(\d{1,3}):([0-5]\d)\s*$/)
        const index = Number(node.closest("[aria-rowindex]")?.getAttribute("aria-rowindex") || 0)
        const image = one(row, "img")?.src
        rows.push({ id, name, subtitle: artist, image: image?.startsWith("https://i.scdn.co/image/") ? image : null,
            seconds: time ? Number(time[1]) * 60 + Number(time[2]) : 0, index })
    }
    if (!rows.length) {
        const empty = list ? signedIn && sidebar : one(root, '[aria-rowcount="1"],[data-testid="empty-state"]') ||
            one(main, '[data-testid="empty-state"],[data-testid="empty-playlist"],[data-testid="liked-songs-empty-state"]')
        return send(empty ? "empty" : "loading", [], !!empty)
    }

    // Keep overlapping rows between viewports so windowed grids retain the original order.
    let viewport = nodes[0].parentElement
    while (viewport && viewport !== document.body) {
        if (viewport.clientHeight > 0 && viewport.scrollHeight > viewport.clientHeight + 2 &&
            /auto|scroll/.test(getComputedStyle(viewport).overflowY)) break
        viewport = viewport.parentElement
    }
    const end = !viewport || viewport === document.body || viewport.scrollTop + viewport.clientHeight >= viewport.scrollHeight - 3
    send("ready", rows, end)
    if (!end) viewport.scrollTop += Math.max(1, Math.floor(viewport.clientHeight * 0.7))
}
