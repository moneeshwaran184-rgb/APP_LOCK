package dev.quietlock

import android.accessibilityservice.AccessibilityService
import android.content.*
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent

class LockService: AccessibilityService() {
 companion object {
  @Volatile var connected = false
  var instance: LockService? = null
  val policy = LockPolicy()
  @Volatile var pending: String? = null
  @Volatile var visibleTarget: String? = null
 }
 private lateinit var vault: Vault
 private var foreground: String? = null
 private val activityCache = android.util.LruCache<String, Boolean>(128)
 private val transientPackages get() = getSystemService(android.view.inputmethod.InputMethodManager::class.java).enabledInputMethodList.map { it.packageName }.toSet()
 private var keyboards = emptySet<String>()
 private fun isActivityWindow(pkg: String, className: String?): Boolean {
  if(className.isNullOrEmpty()) return false
  val key="$pkg/$className"
  activityCache.get(key)?.let { return it }
  val result=runCatching { packageManager.getActivityInfo(ComponentName(pkg,className),0);true }.getOrDefault(false)
  activityCache.put(key,result)
  return result
 }
 private val handler = android.os.Handler(android.os.Looper.getMainLooper())
 private var retry: Runnable? = null
 private fun cancelRetry(){retry?.let{handler.removeCallbacks(it)};retry=null}
 private val screen = object: BroadcastReceiver() {
  override fun onReceive(context: Context?, intent: Intent?) {
   if(intent?.action == Intent.ACTION_SCREEN_OFF) { cancelRetry();policy.clear(); pending = null }
   else foreground?.let { enforce(it) }
  }
 }
 override fun onServiceConnected() {
  instance=this;keyboards=transientPackages;vault = Vault(this); connected = true; policy.clear()
  val filter=IntentFilter().apply {addAction(Intent.ACTION_SCREEN_OFF);addAction(Intent.ACTION_SCREEN_ON);addAction(Intent.ACTION_USER_PRESENT)}
  if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(screen,filter,RECEIVER_NOT_EXPORTED)
  else registerReceiver(screen,filter)
 }
 override fun onAccessibilityEvent(event: AccessibilityEvent?) {
  if (!::vault.isInitialized || !vault.configured) return
  val pkg = event?.packageName?.toString() ?: return
  if (pkg == "com.android.systemui" || pkg in keyboards) return
  // Dialogs, keyboards and background windows do not mean the user left an app.
  if(pkg != packageName && pkg != foreground && !isActivityWindow(pkg,event.className?.toString())) return
  if (pkg == packageName) {
   if (event.className?.toString() == MainActivity::class.java.name) {foreground=pkg;policy.enter(pkg,SystemClock.elapsedRealtime(),vault.prefs.getLong("delay",0))}
   return
  }
  cancelRetry()
  foreground=pkg
  enforce(pkg)
 }
 fun userLeavingLockScreen() {
  cancelRetry()
  foreground=null
  pending=null
 }
 fun recheckAfterTransition() {
  cancelRetry()
  retry=Runnable { foreground?.let { if(visibleTarget!=it){pending=null;enforce(it)} } }
  handler.postDelayed(retry!!,150)
 }
 private fun enforce(pkg: String) {
  if(!getSystemService(android.os.PowerManager::class.java).isInteractive || getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked) return
  val needs = policy.enter(pkg,SystemClock.elapsedRealtime(),vault.prefs.getLong("delay",0))
  if (pkg !in vault.locked) { pending = null; return }
  if(needs && visibleTarget != pkg && pending == pkg) {
   // A target app can replace its splash activity after our first launch.
   // Recheck once for that window event, without a continuous polling loop.
   cancelRetry()
   retry=Runnable { if(foreground==pkg && visibleTarget!=pkg){pending=null;enforce(pkg)} }
   handler.postDelayed(retry!!,150)
  }
  if (needs && visibleTarget != pkg && pending != pkg) {
   pending = pkg
   try { startActivity(Intent(this,UnlockActivity::class.java).putExtra("package",pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)) }
   catch (_: RuntimeException) { pending = null }
  }
 }
 override fun onInterrupt() {
  // This requests stopping accessibility feedback, not disconnecting monitoring.
  // QuietLock produces no feedback; preserve the authenticated app session.
 }
 override fun onDestroy() { instance=null;cancelRetry();connected = false; policy.clear(); pending = null; runCatching { unregisterReceiver(screen) }; super.onDestroy() }
}
