package io.github.mangi.eta.agent.voice

import org.junit.Assert.*
import org.junit.Test

class LockedDailyControlTest {
    @Test fun onlyCompleteReversibleControlsAreDispatchable() {
        assertEquals(LockedDailyControl.TORCH_ON, LockedDailyControl.parse("帮我打开手电筒。"))
        assertEquals(LockedDailyControl.NEXT, LockedDailyControl.parse("下一首"))
        assertEquals(LockedDailyControl.VOLUME_DOWN, LockedDailyControl.parse("声音小一点"))
        assertEquals(LockedDailyControl.BATTERY, LockedDailyControl.parse("还有多少电"))
        for (s in listOf("打开手电筒然后重启", "别关手电筒", "下一首吗", "用root打开手电筒", "关闭定位", "音量调到最大", "暂停后打开相机")) {
            assertNull(s, LockedDailyControl.parse(s))
        }
    }
}
