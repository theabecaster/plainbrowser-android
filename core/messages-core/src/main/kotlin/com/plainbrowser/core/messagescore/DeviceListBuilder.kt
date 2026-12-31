package com.plainbrowser.core.messagescore

enum class DeviceListBuildError {
    /** More than 5: the person picks one to replace, of [DeviceListBuildException.devices]. */
    TooManyDevices,
    DeviceIDReused,
    UnknownDevice,
    WouldBeEmpty,
}

class DeviceListBuildException(val error: DeviceListBuildError, devices: List<ID16> = emptyList()) : MessagesRefusal(error.name) {
    val devices: List<ID16> = java.util.List.copyOf(devices)
}

/**
 * The lists that a device signs for its own account (protocol 5 and 6). Each follows the list that is given, never one that lost at the
 * server: after a 409 the caller builds again on the server's newest.
 */
object DeviceListBuilder {
    data class NewDevice(val id: ID16, val key: Bytes32)

    fun first(account: ID16, accountKey: Bytes32, device: NewDevice, nowMs: ULong): DeviceList =
        DeviceList.of(account, accountKey, 1u, Bytes32.zero, nowMs, listOf(DeviceList.Entry(device.id, device.key, 1u)))

    /** One version may add devices and remove others. */
    fun next(
        head: SignedDeviceList, adding: List<NewDevice> = emptyList(), removing: Set<ID16> = emptySet(), everRemoved: Set<ID16> = emptySet(), nowMs: ULong,
    ): DeviceList {
        val list = head.list
        if (!list.deviceIDs.containsAll(removing)) throw DeviceListBuildException(DeviceListBuildError.UnknownDevice)
        if (adding.any { list.device(it.id) != null || it.id in everRemoved }) throw DeviceListBuildException(DeviceListBuildError.DeviceIDReused)
        // Past the last version there is none: it wraps to 0, which DeviceList refuses.
        val version = list.version + 1uL
        val devices = list.devices.filter { it.deviceID !in removing } + adding.map { DeviceList.Entry(it.id, it.key, version) }
        if (devices.isEmpty()) throw DeviceListBuildException(DeviceListBuildError.WouldBeEmpty)
        if (devices.size > MessagesRules.maxDevicesPerAccount) {
            throw DeviceListBuildException(DeviceListBuildError.TooManyDevices, devices.map { it.deviceID }.sorted())
        }
        return DeviceList.of(list.accountID, list.accountKey, version, head.listHash, nowMs, devices)
    }

    /**
     * The list with which a new device, or one that returns, enrolls (protocol 5 "Returning"): it adds the device, removes the id this phone
     * had before, and removes again what this phone's own chain removed and the server's list still has. When there are 5, [replacing] is the
     * one the person picked.
     */
    fun enrollment(
        serverHead: SignedDeviceList, newDevice: NewDevice, previousDevice: ID16?, ownRemoved: Set<ID16>, replacing: ID16? = null, nowMs: ULong,
    ): DeviceList {
        val gone = serverHead.list.deviceIDs.filterTo(HashSet()) { it in ownRemoved || it == previousDevice }
        if (replacing != null) gone += replacing
        return next(serverHead, listOf(newDevice), gone, ownRemoved, nowMs)
    }

    /** Another account key (protocol 6): the next version after the last list of the old key, signed by the new one, with one new device. */
    fun replacement(
        head: SignedDeviceList, newAccountKey: Bytes32, newDevice: NewDevice, everSeen: Set<ID16> = emptySet(), nowMs: ULong,
    ): DeviceList {
        val list = head.list
        if (newAccountKey == list.accountKey || list.device(newDevice.id) != null || newDevice.id in everSeen) {
            throw DeviceListBuildException(DeviceListBuildError.DeviceIDReused)
        }
        val version = list.version + 1uL
        return DeviceList.of(list.accountID, newAccountKey, version, head.listHash, nowMs, listOf(DeviceList.Entry(newDevice.id, newDevice.key, version)))
    }
}
