#!/usr/bin/env python3
"""
가상 블루투스 진단기 두 개와 테슬라 한 대. 안드로이드 에뮬레이터의 블루투스(netsim) 안에 진짜 기기처럼 나타나요.
  OBDII   클래식 블루투스(SPP), PIN 1234. 흔한 ELM327 미니
  OBDBLE  BLE(FFF0 서비스). BLE 동글
  S…C     테슬라(0211 서비스). 진짜처럼 비컨 신호를 내보내고, 이름은 차대번호로 정해져요
받은 글자는 그대로 가상 차(127.0.0.1:35000)에 넘기고 답을 돌려줘요. 가상 차가 먼저 끊으면 진단기를 뽑은 것처럼 블루투스도 끊어요.
사용법: bt_dongle.py [netsim 주소]     (안 적으면 에뮬레이터가 적어 둔 netsim.ini 에서 찾아요)
"""
import asyncio
import hashlib
import sys

from bumble import hci
from bumble.core import AdvertisingData, UUID
from bumble.device import Device, DeviceConfiguration
from bumble.gatt import Characteristic, CharacteristicValue, Service
from bumble.pairing import PairingConfig, PairingDelegate
from bumble.rfcomm import Server, make_service_sdp_records

SPP = UUID('00001101-0000-1000-8000-00805F9B34FB')
CAR = ('127.0.0.1', 35000)
TESLA = ('127.0.0.1', 35001)
VIN = 'LRWYGCEK5MC123456'


def log(*a):
    print(*a, flush=True)


class Pin(PairingDelegate):
    """화면도 자판도 없는 싼 진단기: 정해진 PIN 만 알아요"""
    def __init__(self):
        super().__init__(PairingDelegate.IoCapability.KEYBOARD_INPUT_ONLY)

    async def get_string(self, max_length):
        log('PIN 을 물어 와서 1234 로 답했어요')
        return '1234'


class Wire:
    """블루투스로 붙은 상대 하나와 가상 차 사이의 전선"""
    def __init__(self, name, send, unplug, to=CAR):
        self.name, self.send, self.unplug, self.to = name, send, unplug, to
        self.early, self.w, self.shut = [], None, False
        self.task = asyncio.create_task(self.run())

    async def run(self):
        try:
            r, self.w = await asyncio.open_connection(*self.to)
            for b in self.early:
                self.w.write(b)
            while data := await r.read(256):
                await self.send(data)
        except OSError as e:
            log(self.name, '가상 차에 못 붙었어요:', e)
        if not self.shut:
            log(self.name, '가상 차가 끊어서 블루투스도 끊어요')
            await self.unplug()

    def put(self, data):
        if self.w:
            self.w.write(bytes(data))
        else:
            self.early.append(bytes(data))

    def close(self):
        self.shut = True
        if self.w:
            self.w.close()


async def classic(source, sink):
    dev = Device.from_config_with_hci(DeviceConfiguration(name='OBDII', classic_enabled=True, le_enabled=False, classic_ssp_enabled=False, classic_sc_enabled=False, class_of_device=0x1F00), source, sink)
    dev.pairing_config_factory = lambda c: PairingConfig(sc=False, mitm=False, bonding=True, delegate=Pin())

    def on_link(c):
        log('OBDII 에 붙었어요:', c.peer_address)
        c.on('disconnection', lambda why: log('OBDII 가 떨어졌어요', why))

    def on_open(dlc):
        log('OBDII 직렬 통로가 열렸어요')

        async def send(b):
            dlc.write(b)
        link = dlc.multiplexer.l2cap_channel.connection
        wire = Wire('OBDII', send, link.disconnect)
        dlc.sink = wire.put
        dlc.on('close', wire.close)
        link.on('disconnection', lambda why: wire.close())
    dev.on('connection', on_link)
    ch = Server(dev).listen(on_open, channel=1)
    dev.sdp_service_records = {0x00010001: make_service_sdp_records(0x00010001, ch, SPP)}
    await dev.power_on()
    await dev.set_discoverable(True)
    await dev.set_connectable(True)
    log('OBDII 준비', dev.public_address)
    return dev


async def ble(source, sink):
    dev = Device.from_config_with_hci(DeviceConfiguration(name='OBDBLE', address=hci.Address('F0:B1:C2:D3:E4:F5'), le_enabled=True), source, sink)
    wires = {}
    note = Characteristic('FFF1', Characteristic.Properties.READ | Characteristic.Properties.NOTIFY, Characteristic.READABLE, b'')

    def on_write(c, value):
        if c in wires:
            wires[c].put(value)
    put = Characteristic('FFF2', Characteristic.Properties.WRITE | Characteristic.Properties.WRITE_WITHOUT_RESPONSE, Characteristic.WRITEABLE, CharacteristicValue(write=on_write))
    dev.add_service(Service('FFF0', [note, put]))
    dev.advertising_data = bytes(AdvertisingData([(AdvertisingData.FLAGS, bytes([6])), (AdvertisingData.COMPLETE_LOCAL_NAME, b'OBDBLE')]))

    def on_link(c):
        log('OBDBLE 에 붙었어요:', c.peer_address)

        async def send(b):
            for i in range(0, len(b), 20):
                await dev.notify_subscriber(c, note, b[i:i + 20])
        wires[c] = Wire('OBDBLE', send, c.disconnect)

        def off(why):
            log('OBDBLE 이 떨어졌어요', why)
            wires.pop(c).close()
        c.on('disconnection', off)
    dev.on('connection', on_link)
    await dev.power_on()
    await dev.start_advertising(auto_restart=True)
    log('OBDBLE 준비')
    return dev


async def tesla(source, sink):
    """테슬라의 휴대폰 열쇠 쪽(공개 규격 teslamotors/vehicle-command). 메시지 풀이는 앱 검사 안의 가상 차가 해요"""
    name = 'S' + hashlib.sha1(VIN.encode()).hexdigest()[:16] + 'C'
    dev = Device.from_config_with_hci(DeviceConfiguration(name=name, address=hci.Address('F0:7E:51:A0:00:01'), le_enabled=True), source, sink)
    wires = {}
    from_car = Characteristic('00000213-b2d1-43f0-9b88-960cebf8b91e', Characteristic.Properties.READ | Characteristic.Properties.INDICATE, Characteristic.READABLE, b'')

    def on_write(c, value):
        if c in wires:
            wires[c].put(value)
    to_car = Characteristic('00000212-b2d1-43f0-9b88-960cebf8b91e', Characteristic.Properties.WRITE | Characteristic.Properties.WRITE_WITHOUT_RESPONSE, Characteristic.WRITEABLE, CharacteristicValue(write=on_write))
    dev.add_service(Service('00000211-b2d1-43f0-9b88-960cebf8b91e', [from_car, to_car]))
    # 진짜 차처럼 광고에는 비컨만, 이름은 되물었을 때의 답에 있어요. 안드로이드는 비컨을 '위치를 알 수 있는 신호'로 봐요
    beacon = bytes.fromhex('4c000215' + '74278bdab64445208f0c720eaf059935' + '00010001' + 'c5')
    dev.advertising_data = bytes(AdvertisingData([(AdvertisingData.FLAGS, bytes([6])), (AdvertisingData.MANUFACTURER_SPECIFIC_DATA, beacon)]))
    dev.scan_response_data = bytes(AdvertisingData([(AdvertisingData.COMPLETE_LOCAL_NAME, name.encode())]))

    def on_link(c):
        log('테슬라에 붙었어요:', c.peer_address)

        async def send(b):
            n = max(20, c.att_mtu - 3)
            for i in range(0, len(b), n):
                await dev.indicate_subscriber(c, from_car, b[i:i + n])
        wires[c] = Wire('테슬라', send, c.disconnect, TESLA)

        def off(why):
            log('테슬라가 떨어졌어요', why)
            wires.pop(c).close()
        c.on('disconnection', off)
    dev.on('connection', on_link)
    await dev.power_on()
    await dev.start_advertising(auto_restart=True)
    log('테슬라 준비', name)
    return dev


async def main():
    from bumble.transport.android_netsim import open_android_netsim_transport
    where = (sys.argv[1] + ',') if len(sys.argv) > 1 else ''
    a = await open_android_netsim_transport(where + 'name=obdii')
    await classic(a.source, a.sink)
    b = await open_android_netsim_transport(where + 'name=obdble')
    await ble(b.source, b.sink)
    c = await open_android_netsim_transport(where + 'name=tesla')
    await tesla(c.source, c.sink)
    log('READY')
    await asyncio.get_running_loop().create_future()


if __name__ == '__main__':
    asyncio.run(main())
