package com.iamuvin.copilot

import android.app.Activity
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/** Grid of every launchable app. Labels load off the main thread; icons load as cells appear. */
class AppsActivity : Activity() {

    override fun onStart() { super.onStart(); MainActivity.ownScreens++ }
    override fun onStop() { MainActivity.ownScreens--; super.onStop() }

    private class App(val label: String, val info: ResolveInfo, var icon: Drawable? = null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val grid = GridView(this).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = (128 * d).toInt()
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            verticalSpacing = (16 * d).toInt()
            val p = (24 * d).toInt()
            setPadding(p, p, p, p)
            clipToPadding = false
        }
        setContentView(grid)
        Thread {
            val pm = packageManager
            val apps = MainActivity.launchables(pm)
                .filter { it.activityInfo.packageName != packageName }
                .map { App(it.loadLabel(pm).toString(), it) }
                .sortedBy { it.label.lowercase(Locale.ROOT) }
            runOnUiThread { grid.adapter = Adapter(apps) }
        }.start()
        grid.setOnItemClickListener { parent, _, pos, _ ->
            val a = (parent.adapter as Adapter).apps[pos].info.activityInfo
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(a.packageName, a.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
    }

    private inner class Adapter(val apps: List<App>) : BaseAdapter() {
        private val d = resources.displayMetrics.density
        override fun getCount() = apps.size
        override fun getItem(position: Int) = apps[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convert: View?, parent: ViewGroup?): View {
            val cell = convert as? LinearLayout ?: LinearLayout(this@AppsActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                minimumHeight = (96 * d).toInt()
                setPadding(0, (8 * d).toInt(), 0, (8 * d).toInt())
                addView(ImageView(context), LinearLayout.LayoutParams((56 * d).toInt(), (56 * d).toInt()))
                addView(TextView(context).apply {
                    textSize = 14f
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, (8 * d).toInt(), 0, 0)
                })
            }
            val app = apps[position]
            val icon = app.icon ?: app.info.loadIcon(packageManager).also { app.icon = it }
            (cell.getChildAt(0) as ImageView).setImageDrawable(icon)
            (cell.getChildAt(1) as TextView).text = app.label
            return cell
        }
    }
}
