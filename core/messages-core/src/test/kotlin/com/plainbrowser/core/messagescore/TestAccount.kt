package com.plainbrowser.core.messagescore

/** An account that signs its own lists, for scripted sequences. A value of its own after [copy], as the Swift tests have it. */
class TestAccount private constructor(val id: ID16, var key: AccountKey, val devices: MutableMap<ID16, DeviceKey>, start: SignedDeviceList?) {
    lateinit var head: SignedDeviceList

    init { if (start != null) head = start }

    constructor(n: Int, device: ID16 = ID16.random()) : this(id(n), AccountKey(), HashMap(), null) {
        val list = DeviceListBuilder.first(id, key.publicKey, new(device), nowMs = 1u)
        head = SignedDeviceList.signing(list, key)
    }

    val firstDevice: ID16 get() = head.list.devices[0].deviceID

    fun copy() = TestAccount(id, key, HashMap(devices), head)

    private fun new(device: ID16) = DeviceListBuilder.NewDevice(device, DeviceKey().also { devices[device] = it }.publicKey)

    fun publish(adding: List<ID16> = emptyList(), removing: Set<ID16> = emptySet()): SignedDeviceList {
        head = SignedDeviceList.signing(DeviceListBuilder.next(head, adding.map(::new), removing, nowMs = 2u), key)
        return head
    }

    fun replaceKey(newDevice: ID16): SignedDeviceList {
        val next = AccountKey()
        head = SignedDeviceList.signing(DeviceListBuilder.replacement(head, next.publicKey, new(newDevice), nowMs = 3u), next)
        key = next
        return head
    }
}

/** A pin that changes in place, so that the sequences read as they do in Swift. */
class Pinned(var pin: ContactTrust) {
    fun offer(source: Place, vararg lists: SignedDeviceList): ListOutcome = take(pin.offer(lists.toList(), source))
    fun offerServerChain(source: Place, vararg lists: SignedDeviceList): ListOutcome = take(pin.offerServerChain(lists.toList(), source))
    fun accept(verified: Boolean) { pin = pin.accepted(verified) }
    private fun take(offered: Offered): ListOutcome = offered.outcome.also { pin = offered.pin }
}

fun pinned(list: SignedDeviceList) = Pinned(ContactTrust.firstContact(list))
fun row(q: Int) = Place.Row(q.toULong(), 0u)
fun asked(ms: ULong): Place = Place.Asked(ms)
fun refused(why: ListRefusal): ListOutcome = ListOutcome.Refused(why)
fun accepted(added: List<ID16> = emptyList(), removed: List<ID16> = emptyList()): ListOutcome = ListOutcome.Accepted(added, removed)
val identityChanged: ListOutcome = ListOutcome.Changed(ChangePrompt.IdentityChanged)
val devicesChanged: ListOutcome = ListOutcome.Changed(ChangePrompt.DevicesChanged)
