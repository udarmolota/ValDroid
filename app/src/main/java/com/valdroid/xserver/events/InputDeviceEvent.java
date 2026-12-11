package com.valdroid.xserver.events;

import com.valdroid.xconnector.XOutputStream;
import com.valdroid.xconnector.XStreamLock;
import com.valdroid.xserver.util.Bitmask;
import com.valdroid.xserver.Window;

import java.io.IOException;

public class InputDeviceEvent extends Event {
    private final byte detail;
    private final int timestamp;
    private final Window root;
    private final Window event;
    private final Window child;
    private final short eventX;
    private final short eventY;
    private final short rootX;
    private final short rootY;
    private final Bitmask state;

    /** The button (1 left, 2 middle, 3 right, 4/5 wheel) or key code: for the log. */
    public int getDetail() {
        return detail & 0xFF;
    }

    public InputDeviceEvent(int code, byte detail, Window root, Window event, Window child, short rootX, short rootY, short eventX, short eventY, Bitmask state) {
        super(code);
        this.detail = detail;
        this.timestamp = (int)System.currentTimeMillis();
        this.root = root;
        this.event = event;
        this.child = child;
        this.rootX = rootX;
        this.rootY = rootY;
        this.eventX = eventX;
        this.eventY = eventY;
        this.state = state;
    }

    @Override
    public void send(short sequenceNumber, XOutputStream outputStream) throws IOException {
        try (XStreamLock lock = outputStream.lock()) {
            outputStream.writeByte(code);
            outputStream.writeByte(detail);
            outputStream.writeShort(sequenceNumber);
            outputStream.writeInt(timestamp);
            outputStream.writeInt(root.id);
            outputStream.writeInt(event.id);
            outputStream.writeInt(child != null ? child.id : 0);
            outputStream.writeShort(rootX);
            outputStream.writeShort(rootY);
            outputStream.writeShort(eventX);
            outputStream.writeShort(eventY);
            outputStream.writeShort((short)state.getBits());
            outputStream.writeByte((byte)1);
            outputStream.writeByte((byte)0);
        }
    }
}
