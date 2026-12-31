package com.firesky.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore

/** Both Home and a paired phone resolve a card on the TV. No remote intents or URLs. */
internal object TvLaunch {
    private fun start(ctx: Context, intent: Intent) = runCatching {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    fun view(ctx: Context, link: String?, pkg: String?) = link != null &&
        start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(pkg))

    fun open(ctx: Context, s: HomeState, c: Card): Boolean {
        fun app(): Boolean {
            val target = s.app(c.pkg) ?: return false
            return start(ctx, Intent(target.launch).addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        }
        return when (c.kind) {
            Kind.KODI, Kind.TITLE, Kind.RESUME -> s.playback(c).open({ view(ctx, it, c.pkg) }, ::app)
            Kind.APP, Kind.USUAL -> app()
            Kind.PS5, Kind.HDMI -> Input.switchTo(ctx, c.port)
            else -> false
        }
    }

    /**
     * YouTube's results for [query]. Of the forms tried on a TV, only this one works: without the
     * address it doesn't start, a web address opens its home page, and the same address as a plain
     * link becomes a question about whatever video is open.
     */
    fun youtube(ctx: Context, query: String): Boolean =
        start(ctx, Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH, Uri.parse("youtube://search?query=" + Uri.encode(query)))
            .setPackage(YOUTUBE))
}
