package dev.quietlock
import org.junit.Assert.*
import org.junit.Test
class LockPolicyTest {
 @Test fun internalSectionsKeepSession(){val p=LockPolicy();p.unlock("instagram");repeat(100){assertFalse(p.enter("instagram",it*1000L,0))}}
 @Test fun firstVisitNeedsAuthentication(){assertTrue(LockPolicy().enter("app",0,0))}
 @Test fun stayingInAppPreservesGrant(){val p=LockPolicy();p.unlock("a");assertFalse(p.enter("a",10000,0))}
 @Test fun leavingImmediatelyRelocks(){val p=LockPolicy();p.unlock("a");p.enter("b",10,0);assertTrue(p.enter("a",11,0))}
 @Test fun gracePeriodExpiresAtBoundary(){val p=LockPolicy();p.unlock("a");p.enter("b",10,100);assertTrue(p.enter("a",110,100))}
 @Test fun returningWithinGracePreservesGrant(){val p=LockPolicy();p.unlock("a");p.enter("b",10,100);assertFalse(p.enter("a",109,100))}
 @Test fun stayingAfterGraceReturnDoesNotExpire(){val p=LockPolicy();p.unlock("a");p.enter("b",10,100);assertFalse(p.enter("a",50,100));assertFalse(p.enter("a",500,100))}
 @Test fun screenOffClearsAllGrants(){val p=LockPolicy();p.unlock("a");p.clear();assertTrue(p.enter("a",1,1000))}
 @Test fun grantIsPerApp(){val p=LockPolicy();p.unlock("a");assertTrue(p.enter("b",1,1000))}
}
