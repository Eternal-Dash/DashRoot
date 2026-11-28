package com.dashroot.ui

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReadinessAndMaterialsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun rebootEvidenceRequiresIncreasingKnownBootCounters() {
        assertTrue(bootCountAdvanced(19, 20))
        assertFalse(bootCountAdvanced(19, 19))
        assertFalse(bootCountAdvanced(-1, 20))
        assertFalse(bootCountAdvanced(19, -1))
        assertFalse(bootCountAdvanced(3, 1))
    }

    @Test fun batteryBoundaryAndExternalPower() {
        assertNotNull(PowerReading(14, false).modificationPause)
        assertNull(PowerReading(15, false).modificationPause)
        assertNull(PowerReading(1, true).modificationPause)
        assertNotNull(PowerReading(null, false).modificationPause)
        assertNull(PowerReading(null, true).modificationPause)
    }

    @Test fun otaDistinguishesWaitingBusyAndUnknown() {
        fun state(line: String) = parseOtaState("[INFO] onStatusUpdate($line, 0.1)")
        assertEquals(OtaState.IDLE, state("UPDATE_STATUS_IDLE (0)"))
        assertEquals(OtaState.REBOOT, state("UPDATED_NEED_REBOOT (6)"))
        assertEquals(OtaState.BUSY, state("DOWNLOADING (3)"))
        assertEquals(OtaState.UNKNOWN, parseOtaState("permission denied; service running"))
        assertEquals(OtaState.UNKNOWN, state("NEW_VENDOR_STATE (99)"))
    }

    private val root: File get() = temporary.root
    private fun makeRecords(): List<MaterialRecord> {
        val dir = File(root, "FactoryImage").also { it.mkdirs() }
        return factoryPartitionBases.map {
            val f = File(dir, "$it.img").apply { writeText("sample-$it") }
            MaterialRecord(it + "_a", f.name, f.length(), MessageDigest.getInstance("SHA-256").digest(f.readBytes()).hexDigest())
        }
    }

    private fun rejected(records: List<MaterialRecord>) {
        assertThrows(IllegalStateException::class.java) { runBlocking { verifyMaterialFiles(root, BootSlot.A, records) } }
    }

    @Test fun completeSetCanBeReadWithoutDevicePermissions() = runBlocking {
        verifyMaterialFiles(root, BootSlot.A, makeRecords())
    }

    @Test fun rejectsWrongSlotAndNoncanonicalOrDuplicateNames() {
        val list = makeRecords()
        rejected(list.drop(1))
        rejected(list.drop(1) + list.last())
        rejected(listOf(list.first().copy(file = "../abl.img")) + list.drop(1))
        rejected(listOf(list.first().copy(partition = "abl_b")) + list.drop(1))
    }

    @Test fun allowMissingOptionalVerifiesActualSubsetWhileStillRequiringMandatoryPartitions() = runBlocking {
        val all = makeRecords()
        val withoutRecovery = all.filterNot { it.file == "recovery.img" }
        verifyMaterialFiles(root, BootSlot.A, withoutRecovery, allowMissingOptional = true)

        val withoutVbmeta = all.filterNot { it.file == "vbmeta.img" }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { verifyMaterialFiles(root, BootSlot.A, withoutVbmeta, allowMissingOptional = true) }
        }
        Unit
    }

    @Test fun detectsMissingOrChangedFilesEvenWithSameSize() {
        val list = makeRecords()
        val file = File(root, "FactoryImage/abl.img")
        file.writeBytes(ByteArray(file.length().toInt()))
        rejected(list)
        file.delete()
        rejected(list)
    }
}
