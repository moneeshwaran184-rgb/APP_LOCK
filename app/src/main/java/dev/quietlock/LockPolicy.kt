package dev.quietlock

class LockPolicy {
 private val leftAt = mutableMapOf<String, Long>()
 private val granted = mutableSetOf<String>()
 private var current: String? = null
 fun enter(pkg: String, now: Long, delay: Long): Boolean {
  if (current != pkg) {
   current?.let { if (it in granted) leftAt[it] = now }
   current = pkg
  }
  val left = leftAt.remove(pkg)
  if (left != null && now - left >= delay) granted.remove(pkg)
  return pkg !in granted
 }
 fun unlock(pkg: String) { granted.add(pkg); leftAt.remove(pkg); current = pkg }
 fun clear() { granted.clear(); leftAt.clear(); current = null }
}
