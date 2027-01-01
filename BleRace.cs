using System;
using System.Collections.Generic;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Advertisement;
using Windows.Devices.Bluetooth.GenericAttributeProfile;
using Windows.Devices.Enumeration;
using Windows.Storage.Streams;

sealed class BleRace : IDisposable
{
    static readonly Guid ControlService = new Guid("5052494d-2dab-0341-6972-6f6861424c45");
    static readonly Guid WriteId = new Guid("43484152-2dab-3241-6972-6f6861424c45");
    static readonly Guid NotifyId = new Guid("43484152-2dab-3141-6972-6f6861424c45");
    static readonly object cacheLock = new object();
    static Dictionary<ulong, BluetoothAddressType> remembered = new Dictionary<ulong, BluetoothAddressType>();

    readonly BluetoothLEDevice device;
    readonly GattDeviceService service;
    readonly GattSession session;
    readonly GattCharacteristic writer, notifier;
    readonly object receivedLock = new object();
    readonly List<byte> received = new List<byte>();
    readonly AutoResetEvent arrived = new AutoResetEvent(false);
    bool disposed;
    bool subscribed;
    public ulong RemoteAddress { get { return device == null ? 0 : device.BluetoothAddress; } }
    public string RemoteMac
    {
        get
        {
            ulong a = RemoteAddress;
            if (a == 0) return "";
            string h = a.ToString("X12");
            return string.Join(":", Enumerable.Range(0, 6).Select(i => h.Substring(i * 2, 2)));
        }
    }
    public string ServiceInfo { get { return "GATT Airoha BLE"; } }

    public static async Task<int?> ProbeRssi(int waitMs = 1200)
    {
        int? best = null;
        ulong classicAddress = 0;
        try { classicAddress = BluetoothDevices.FindPairedAddress(); } catch { }
        string classicText = classicAddress.ToString("X12");
        byte[] classicBytes = Enumerable.Range(0, 6).Select(i => Convert.ToByte(classicText.Substring(2 * i, 2), 16)).ToArray();
        string normal = BitConverter.ToString(classicBytes);
        string reverse = BitConverter.ToString(classicBytes.Reverse().ToArray());
        var gate = new object();
        var watcher = new BluetoothLEAdvertisementWatcher { ScanningMode = BluetoothLEScanningMode.Active };
        watcher.Received += (sender, update) =>
        {
            bool match = IsN5(update.Advertisement.LocalName) || update.Advertisement.ServiceUuids.Contains(ControlService);
            if (!match && classicAddress != 0)
            {
                foreach (var item in update.Advertisement.ManufacturerData)
                {
                    using (var reader = DataReader.FromBuffer(item.Data))
                    {
                        byte[] bytes = new byte[reader.UnconsumedBufferLength];
                        reader.ReadBytes(bytes);
                        string manufacturer = BitConverter.ToString(bytes);
                        if (manufacturer.Contains(normal) || manufacturer.Contains(reverse)) { match = true; break; }
                    }
                }
            }
            if (!match) return;
            lock (gate)
            {
                if (!best.HasValue || update.RawSignalStrengthInDBm > best.Value)
                    best = update.RawSignalStrengthInDBm;
            }
        };
        watcher.Start();
        try { await Task.Delay(waitMs).ConfigureAwait(false); }
        finally { watcher.Stop(); }
        lock (gate) return best;
    }

    BleRace(BluetoothLEDevice device, GattDeviceService service, GattSession session, GattCharacteristic writer, GattCharacteristic notifier)
    {
        this.device = device;
        this.service = service;
        this.session = session;
        this.writer = writer;
        this.notifier = notifier;
        notifier.ValueChanged += OnValue;
    }

    public static async Task<BleRace> Connect(bool pair,bool quick=false)
    {
        var matches = new Dictionary<ulong, BluetoothAddressType>();
        ulong classicAddress = BluetoothDevices.FindPairedAddress();
        string classicText = classicAddress.ToString("X12");
        byte[] classicBytes = Enumerable.Range(0, 6).Select(i => Convert.ToByte(classicText.Substring(2 * i, 2), 16)).ToArray();
        string normal = BitConverter.ToString(classicBytes);
        string reverse = BitConverter.ToString(classicBytes.Reverse().ToArray());
        var watcher = new BluetoothLEAdvertisementWatcher { ScanningMode = BluetoothLEScanningMode.Active };
        watcher.Received += (sender, update) =>
        {
            bool candidate = IsN5(update.Advertisement.LocalName) || update.Advertisement.ServiceUuids.Contains(ControlService);
            if (!candidate && classicAddress != 0)
            {
                foreach (var item in update.Advertisement.ManufacturerData)
                {
                    using (var reader = DataReader.FromBuffer(item.Data))
                    {
                        byte[] bytes = new byte[reader.UnconsumedBufferLength];
                        reader.ReadBytes(bytes);
                        string manufacturer = BitConverter.ToString(bytes);
                        if (manufacturer.Contains(normal) || manufacturer.Contains(reverse)) { candidate = true; break; }
                    }
                }
            }
            if (candidate) lock (matches) matches[update.BluetoothAddress] = update.BluetoothAddressType;
        };
        watcher.Start();
        try { await Task.Delay(quick?650:3500).ConfigureAwait(false); }
        finally { watcher.Stop(); }

        Dictionary<ulong, BluetoothAddressType> candidates;
        lock (matches) candidates = new Dictionary<ulong, BluetoothAddressType>(matches);
        lock (cacheLock)
        {
            foreach (var target in remembered)
                if (!candidates.ContainsKey(target.Key)) candidates.Add(target.Key, target.Value);
        }

        var paired = await AsTask<DeviceInformationCollection>(
            DeviceInformation.FindAllAsync(BluetoothLEDevice.GetDeviceSelectorFromPairingState(true))).ConfigureAwait(false);
        string[] pairedNames = paired.Where(item => IsN5(item.Name)).Select(item => item.Id).Distinct().ToArray();
        if (pairedNames.Length > 1) throw new InvalidOperationException("发现多台已配对的 N5 蓝牙 LE 设备");

        BluetoothLEDevice endpoint = null;
        if (pairedNames.Length == 1)
            endpoint = await AsTask<BluetoothLEDevice>(BluetoothLEDevice.FromIdAsync(pairedNames[0])).ConfigureAwait(false);
        else
        {
            foreach (var target in candidates)
            {
                var found = await AsTask<BluetoothLEDevice>(
                    BluetoothLEDevice.FromBluetoothAddressAsync(target.Key, target.Value)).ConfigureAwait(false);
                if (found == null) continue;
                if (!IsN5(found.Name)) { found.Dispose(); continue; }
                if (endpoint != null)
                {
                    found.Dispose();
                    endpoint.Dispose();
                    throw new InvalidOperationException("附近有多台 N5 蓝牙 LE 设备");
                }
                endpoint = found;
                lock (cacheLock) remembered = new Dictionary<ulong, BluetoothAddressType> { { target.Key, target.Value } };
            }
        }
        if (endpoint == null) throw new InvalidOperationException("未发现 AKG N5 Hybrid-LE 控制设备");

        GattDeviceService control = null;
        GattSession session = null;
        BleRace link = null;
        try
        {
            if (pair && !endpoint.DeviceInformation.Pairing.IsPaired)
            {
                var pairingResult = await AsTask<DevicePairingResult>(endpoint.DeviceInformation.Pairing.PairAsync(
                    DevicePairingProtectionLevel.Encryption)).ConfigureAwait(false);
                if (pairingResult.Status != DevicePairingResultStatus.Paired &&
                    pairingResult.Status != DevicePairingResultStatus.AlreadyPaired)
                    throw new InvalidOperationException("Windows 蓝牙 LE 配对失败：" + pairingResult.Status);
            }
            session = await AsTask<GattSession>(GattSession.FromDeviceIdAsync(endpoint.BluetoothDeviceId)).ConfigureAwait(false);
            if (session != null && session.CanMaintainConnection) session.MaintainConnection = true;
            var services = await AsTask<GattDeviceServicesResult>(
                endpoint.GetGattServicesForUuidAsync(ControlService, BluetoothCacheMode.Uncached)).ConfigureAwait(false);
            if (services.Status != GattCommunicationStatus.Success || services.Services.Count != 1)
                throw new InvalidOperationException("N5 蓝牙控制服务不可用：" + services.Status);
            control = services.Services[0];
            var writing = await AsTask<GattCharacteristicsResult>(
                control.GetCharacteristicsForUuidAsync(WriteId, BluetoothCacheMode.Cached)).ConfigureAwait(false);
            var reading = await AsTask<GattCharacteristicsResult>(
                control.GetCharacteristicsForUuidAsync(NotifyId, BluetoothCacheMode.Cached)).ConfigureAwait(false);
            if (writing.Status != GattCommunicationStatus.Success || reading.Status != GattCommunicationStatus.Success ||
                writing.Characteristics.Count != 1 || reading.Characteristics.Count != 1)
                throw new InvalidOperationException("蓝牙控制特征不可用：" + writing.Status + " / " + reading.Status);

            link = new BleRace(endpoint, control, session, writing.Characteristics[0], reading.Characteristics[0]);
            await link.Subscribe().ConfigureAwait(false);
            return link;
        }
        catch (COMException ex)
        {
            if (link != null) link.Dispose();
            else { if (control != null) control.Dispose(); if (session != null) session.Dispose(); endpoint.Dispose(); }
            if (ex.ErrorCode == unchecked((int)0x8065000F))
                throw new InvalidOperationException("耳机要求加密连接，请配对 AKG N5 Hybrid-LE", ex);
            throw;
        }
        catch
        {
            if (link != null) link.Dispose();
            else { if (control != null) control.Dispose(); if (session != null) session.Dispose(); endpoint.Dispose(); }
            throw;
        }
    }

    async Task Subscribe()
    {
        for (int attempt = 0; attempt < 3; attempt++)
        {
            try
            {
                var status = await AsTask<GattCommunicationStatus>(notifier.WriteClientCharacteristicConfigurationDescriptorAsync(
                    GattClientCharacteristicConfigurationDescriptorValue.Notify)).ConfigureAwait(false);
                if (status == GattCommunicationStatus.Success) { subscribed = true; return; }
                if (attempt == 2) throw new InvalidOperationException("订阅耳机状态失败：" + status);
            }
            catch (COMException ex)
            {
                if (ex.ErrorCode != unchecked((int)0x8065000D) || attempt == 2) throw;
            }
            await Task.Delay(450).ConfigureAwait(false);
        }
    }

    static bool IsN5(string name)
    {
        return string.Equals(name, "AKG N5 Hybrid", StringComparison.OrdinalIgnoreCase) ||
            string.Equals(name, "AKG N5 Hybrid-LE", StringComparison.OrdinalIgnoreCase);
    }

    public byte[] Exchange(ushort command, byte[] payload, Predicate<List<byte>> matches)
    {
        byte[] frame = new byte[payload.Length + 6];
        frame[0] = 5;
        frame[1] = 0x5A;
        frame[2] = (byte)(payload.Length + 2);
        frame[3] = (byte)((payload.Length + 2) >> 8);
        frame[4] = (byte)command;
        frame[5] = (byte)(command >> 8);
        payload.CopyTo(frame, 6);
        lock (receivedLock) received.Clear();
        using (var data = new DataWriter())
        {
            data.WriteBytes(frame);
            GattWriteOption option = (writer.CharacteristicProperties & GattCharacteristicProperties.Write) != 0
                ? GattWriteOption.WriteWithResponse : GattWriteOption.WriteWithoutResponse;
            try
            {
                if (AsTask<GattCommunicationStatus>(writer.WriteValueAsync(data.DetachBuffer(), option))
                    .GetAwaiter().GetResult() != GattCommunicationStatus.Success) return null;
            }
            catch (COMException ex)
            {
                // Some firmware versions reject an individual command at the GATT layer.
                if (ex.ErrorCode == unchecked((int)0x8065000D)) return null;
                throw;
            }
        }

        var timer = System.Diagnostics.Stopwatch.StartNew();
        while (timer.ElapsedMilliseconds < (command==0x0e13 && payload[0]==0 ? 15000 : 1000))
        {
            lock (receivedLock)
            {
                while (received.Count >= 6)
                {
                    int size = 4 + received[2] + (received[3] << 8);
                    if (received[0] != 5 || size < 6 || size > 512) { received.RemoveAt(0); continue; }
                    if (received.Count < size) break;
                    var response = received.GetRange(0, size);
                    received.RemoveRange(0, size);
                    if (response[4] == (byte)command && response[5] == (byte)(command >> 8) && matches(response))
                        return response.ToArray();
                }
            }
            arrived.WaitOne(80);
        }
        return null;
    }

    void OnValue(GattCharacteristic sender, GattValueChangedEventArgs update)
    {
        using (var data = DataReader.FromBuffer(update.CharacteristicValue))
        {
            byte[] bytes = new byte[data.UnconsumedBufferLength];
            data.ReadBytes(bytes);
            lock (receivedLock)
            {
                if (disposed) return;
                received.AddRange(bytes);
                if (received.Count > 4096) received.Clear();
                arrived.Set();
            }
        }
    }

    public void Dispose()
    {
        notifier.ValueChanged -= OnValue;
        lock (receivedLock)
        {
            disposed = true;
            arrived.Dispose();
        }
        if (subscribed)
        {
            try
            {
                AsTask<GattCommunicationStatus>(notifier.WriteClientCharacteristicConfigurationDescriptorAsync(
                    GattClientCharacteristicConfigurationDescriptorValue.None)).Wait(500);
            }
            catch (COMException) { }
            catch (AggregateException) { }
        }
        service.Dispose();
        if (session != null) session.Dispose();
        device.Dispose();
    }

    // The .NET Framework compiler and the OS metadata project IAsyncOperation differently.
    static Task<T> AsTask<T>(object operation)
    {
        return (Task<T>)ConvertTask.MakeGenericMethod(typeof(T)).Invoke(null, new[] { operation });
    }

    static readonly System.Reflection.MethodInfo ConvertTask = typeof(System.WindowsRuntimeSystemExtensions).GetMethods()
        .Single(method => method.Name == "AsTask" && method.IsGenericMethodDefinition &&
            method.GetGenericArguments().Length == 1 && method.GetParameters().Length == 1 &&
            method.GetParameters()[0].ParameterType.Name.StartsWith("IAsyncOperation", StringComparison.Ordinal));
}
