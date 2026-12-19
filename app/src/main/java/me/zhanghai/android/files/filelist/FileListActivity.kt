package me.zhanghai.android.files.filelist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.view.GravityCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.MutableLiveData
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import java8.nio.file.Path
import java8.nio.file.Paths
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.apps.InstalledAppsFragment
import me.zhanghai.android.files.databinding.FileListActivityBinding
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.navigation.NavigationFragment
import me.zhanghai.android.files.util.createIntent
import me.zhanghai.android.files.util.extraPath
import me.zhanghai.android.files.util.putArgs

class FileListActivity : AppActivity(), NavigationFragment.Listener {
    private lateinit var binding: FileListActivityBinding
    private lateinit var pagerAdapter: TabsPagerAdapter
    private lateinit var navigationFragment: NavigationFragment
    private var currentPinnedTabs: List<PinnedTabsManager.PinnedTab> = emptyList()
    private val currentPathLiveData = MutableLiveData<Path>()

    private var drawerSwipeTracking = false
    private var drawerSwipeTriggered = false
    private var drawerSwipePointerId = MotionEvent.INVALID_POINTER_ID
    private var drawerSwipeDownX = 0f
    private var drawerSwipeDownY = 0f
    private val drawerSwipeTouchSlop by lazy {
        ViewConfiguration.get(this).scaledTouchSlop
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        handleDrawerSwipe(ev)
        return super.dispatchTouchEvent(ev)
    }

    private fun handleDrawerSwipe(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                drawerSwipeTracking = false
                drawerSwipeTriggered = false
                drawerSwipePointerId = MotionEvent.INVALID_POINTER_ID
                if (binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    return
                }
                val width = binding.drawerLayout.width
                val height = binding.drawerLayout.height
                if (width == 0 || height == 0) {
                    return
                }
                val x = ev.x
                val y = ev.y
                if (x <= width * DRAWER_SWIPE_MAX_START_X_FRACTION &&
                    y <= height * DRAWER_SWIPE_MAX_START_Y_FRACTION
                ) {
                    drawerSwipeTracking = true
                    drawerSwipePointerId = ev.getPointerId(0)
                    drawerSwipeDownX = x
                    drawerSwipeDownY = y
                    // Prevent the pager from consuming this gesture as a tab switch.
                    binding.viewPager.isUserInputEnabled = false
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (!drawerSwipeTracking || drawerSwipeTriggered) {
                    return
                }
                val pointerIndex = ev.findPointerIndex(drawerSwipePointerId)
                if (pointerIndex < 0) {
                    return
                }
                val dx = ev.getX(pointerIndex) - drawerSwipeDownX
                val dy = ev.getY(pointerIndex) - drawerSwipeDownY
                if (dx > drawerSwipeTouchSlop * 2 && dx > kotlin.math.abs(dy) * 1.5f) {
                    drawerSwipeTriggered = true
                    openDrawer()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (drawerSwipeTracking) {
                    binding.viewPager.isUserInputEnabled = currentPinnedTabs.isNotEmpty()
                }
                drawerSwipeTracking = false
                drawerSwipeTriggered = false
                drawerSwipePointerId = MotionEvent.INVALID_POINTER_ID
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = FileListActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        me.zhanghai.android.files.theme.custom.GlassThemeHelper.applyDrawerGlass(binding.navigationFragment)

        if (savedInstanceState == null) {
            navigationFragment = NavigationFragment()
            supportFragmentManager.commit { add(R.id.navigationFragment, navigationFragment) }
        } else {
            navigationFragment = supportFragmentManager.findFragmentById(R.id.navigationFragment)
                as NavigationFragment
        }
        navigationFragment.listener = this

        PinnedTabsManager.ensureLoaded(this)
        pagerAdapter = TabsPagerAdapter()
        binding.viewPager.adapter = pagerAdapter
        binding.viewPager.offscreenPageLimit = 3
        binding.viewPager.getChildAt(0)?.overScrollMode = android.view.View.OVER_SCROLL_NEVER

        binding.viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                val frag = findFragmentAt(position) as? FileListFragment
                frag?.let { currentPathLiveData.value = it.currentPath }
            }
        })

        PinnedTabsManager.tabsLiveData.observe(this) { tabs ->
            currentPinnedTabs = tabs
            pagerAdapter.notifyDataSetChanged()
            binding.viewPager.isUserInputEnabled = tabs.isNotEmpty()
        }
    }

    private fun findFragmentAt(position: Int): Fragment? =
        supportFragmentManager.findFragmentByTag("f${pagerAdapter.getItemId(position)}")

    private fun mainFragment(): FileListFragment? = findFragmentAt(0) as? FileListFragment

    fun openDrawer() {
        binding.drawerLayout.openDrawer(GravityCompat.START)
    }

    fun switchToTab(id: String) {
        val idx = currentPinnedTabs.indexOfFirst { it.id == id }
        if (idx >= 0) {
            binding.viewPager.setCurrentItem(idx + 1, true)
        }
    }

    fun notifyFragmentPathChanged(fragment: FileListFragment, path: Path) {
        val cur = findFragmentAt(binding.viewPager.currentItem)
        if (cur === fragment) {
            currentPathLiveData.value = path
        }
    }

    override val currentPath: Path
        get() = (findFragmentAt(binding.viewPager.currentItem) as? FileListFragment)?.currentPath
            ?: mainFragment()?.currentPath
            ?: currentPathLiveData.value
            ?: Paths.get("/")

    override fun navigateTo(path: Path) {
        val cur = findFragmentAt(binding.viewPager.currentItem) as? FileListFragment
        if (cur != null) {
            cur.navigateTo(path)
        } else {
            binding.viewPager.setCurrentItem(0, false)
            mainFragment()?.navigateTo(path)
        }
    }

    override fun navigateToRoot(path: Path) {
        val cur = findFragmentAt(binding.viewPager.currentItem) as? FileListFragment
        if (cur != null) {
            cur.navigateToRoot(path)
        } else {
            binding.viewPager.setCurrentItem(0, false)
            mainFragment()?.navigateToRoot(path)
        }
    }

    override fun navigateToDefaultRoot() {
        val cur = findFragmentAt(binding.viewPager.currentItem) as? FileListFragment
        if (cur != null) {
            cur.navigateToDefaultRoot()
        } else {
            binding.viewPager.setCurrentItem(0, false)
            mainFragment()?.navigateToDefaultRoot()
        }
    }

    override fun observeCurrentPath(owner: LifecycleOwner, observer: (Path) -> Unit) {
        currentPathLiveData.observe(owner, observer)
    }

    override fun closeNavigationDrawer() {
        binding.drawerLayout.closeDrawer(GravityCompat.START)
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        val currentFrag = findFragmentAt(binding.viewPager.currentItem) as? FileListFragment
        if (currentFrag != null && currentFrag.onKeyShortcut(keyCode, event)) {
            return true
        }
        return super.onKeyShortcut(keyCode, event)
    }

    private inner class TabsPagerAdapter : FragmentStateAdapter(this) {
        override fun getItemCount(): Int = 1 + currentPinnedTabs.size

        override fun getItemId(position: Int): Long =
            if (position == 0) 0L else currentPinnedTabs[position - 1].id.hashCode().toLong()

        override fun containsItem(itemId: Long): Boolean =
            itemId == 0L || currentPinnedTabs.any { it.id.hashCode().toLong() == itemId }

        override fun createFragment(position: Int): Fragment {
            if (position == 0) {
                return FileListFragment().putArgs(FileListFragment.Args(intent))
            }
            val tab = currentPinnedTabs[position - 1]
            return when (tab.type) {
                PinnedTabsManager.TabType.APPS -> InstalledAppsFragment.newEmbeddedInstance()
                PinnedTabsManager.TabType.FOLDER -> {
                    val p = tab.toPathOrNull()
                    val tabIntent = if (p != null) createViewIntent(p) else intent
                    FileListFragment().putArgs(FileListFragment.Args(tabIntent))
                }
            }
        }
    }

    companion object {
        private const val DRAWER_SWIPE_MAX_START_X_FRACTION = 0.25f
        private const val DRAWER_SWIPE_MAX_START_Y_FRACTION = 0.5f

        fun createViewIntent(path: Path): Intent =
            FileListActivity::class.createIntent()
                .setAction(Intent.ACTION_VIEW)
                .apply { extraPath = path }
    }

    class OpenFileContract : ActivityResultContract<List<MimeType>, Path?>() {
        override fun createIntent(context: Context, input: List<MimeType>): Intent =
            FileListActivity::class.createIntent()
                .setAction(Intent.ACTION_OPEN_DOCUMENT)
                .setType(MimeType.ANY.value)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_MIME_TYPES, input.map { it.value }.toTypedArray())

        override fun parseResult(resultCode: Int, intent: Intent?): Path? =
            if (resultCode == RESULT_OK) intent?.extraPath else null
    }

    class CreateFileContract : ActivityResultContract<Triple<MimeType, String?, Path?>, Path?>() {
        override fun createIntent(
            context: Context,
            input: Triple<MimeType, String?, Path?>
        ): Intent =
            FileListActivity::class.createIntent()
                .setAction(Intent.ACTION_CREATE_DOCUMENT)
                .setType(input.first.value)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .apply {
                    input.second?.let { putExtra(Intent.EXTRA_TITLE, it) }
                    input.third?.let { extraPath = it }
                }

        override fun parseResult(resultCode: Int, intent: Intent?): Path? =
            if (resultCode == RESULT_OK) intent?.extraPath else null
    }

    class OpenDirectoryContract : ActivityResultContract<Path?, Path?>() {
        override fun createIntent(context: Context, input: Path?): Intent =
            FileListActivity::class.createIntent()
                .setAction(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .apply { input?.let { extraPath = it } }

        override fun parseResult(resultCode: Int, intent: Intent?): Path? =
            if (resultCode == RESULT_OK) intent?.extraPath else null
    }
}
