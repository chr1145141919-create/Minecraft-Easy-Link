package com.mcel.client;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;

public class Socks5Forwarder {
    private final String socksHost;
    private final int socksPort;
    private final String targetHost;
    private final int targetPort;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;

    public Socks5Forwarder(String string, int n, String string2, int n2) {
        this.socksHost = string;
        this.socksPort = n;
        this.targetHost = string2;
        this.targetPort = n2;
    }

    public int start() throws IOException {
        this.serverSocket = new ServerSocket(0);
        return this.startInternal();
    }

    public void startOnPort(int n) throws IOException {
        this.serverSocket = new ServerSocket(n);
        this.startInternal();
    }

    private int startInternal() {
        int n = this.serverSocket.getLocalPort();
        this.running = true;
        this.acceptThread = new Thread(() -> {
            while (this.running) {
                try {
                    Socket socket = this.serverSocket.accept();
                    new Thread(() -> this.handleClient(socket), "mcel-socks5-forward").start();
                }
                catch (IOException iOException) {
                    if (!this.running) continue;
                    System.err.println("[MCEL] SOCKS5\u8f6c\u53d1\u63a5\u53d7\u8fde\u63a5\u5931\u8d25: " + iOException.getMessage());
                }
            }
        }, "mcel-socks5-accept");
        this.acceptThread.setDaemon(true);
        this.acceptThread.start();
        return n;
    }

    public void stop() {
        this.running = false;
        try {
            if (this.serverSocket != null) {
                this.serverSocket.close();
            }
        }
        catch (IOException iOException) {
        }
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    private void handleClient(Socket socket) {
        Socket socket2 = null;
        try {
            socket2 = new Socket();
            socket2.connect(new InetSocketAddress(this.socksHost, this.socksPort), 5000);
            InputStream inputStream = socket2.getInputStream();
            OutputStream outputStream = socket2.getOutputStream();
            outputStream.write(new byte[]{5, 1, 0});
            outputStream.flush();
            byte[] byArray = new byte[2];
            this.readFully(inputStream, byArray);
            if (byArray[0] != 5 || byArray[1] != 0) {
                throw new IOException("SOCKS5 \u63e1\u624b\u5931\u8d25");
            }
            String[] stringArray = this.targetHost.split("\\.");
            byte[] byArray2 = new byte[4];
            for (int i = 0; i < 4; ++i) {
                byArray2[i] = (byte)Integer.parseInt(stringArray[i]);
            }
            ByteBuffer byteBuffer = ByteBuffer.allocate(10);
            byteBuffer.put((byte)5);
            byteBuffer.put((byte)1);
            byteBuffer.put((byte)0);
            byteBuffer.put((byte)1);
            byteBuffer.put(byArray2);
            byteBuffer.putShort((short)this.targetPort);
            outputStream.write(byteBuffer.array());
            outputStream.flush();
            byte[] byArray3 = new byte[4];
            this.readFully(inputStream, byArray3);
            if (byArray3[1] != 0) {
                throw new IOException("SOCKS5 CONNECT \u5931\u8d25, code=" + byArray3[1]);
            }
            byte by = byArray3[3];
            if (by == 1) {
                this.readFully(inputStream, new byte[6]);
            } else if (by == 3) {
                byte[] lenBuf = new byte[1];
                this.readFully(inputStream, lenBuf);
                this.readFully(inputStream, new byte[lenBuf[0] + 2]);
            } else if (by == 4) {
                this.readFully(inputStream, new byte[18]);
            }
            InputStream remoteIn = socket.getInputStream();
            OutputStream remoteOut = socket.getOutputStream();
            Thread thread = this.pipe(remoteIn, outputStream, "mcel-pipe-c2p");
            Thread thread2 = this.pipe(inputStream, remoteOut, "mcel-pipe-p2c");
            thread.join();
            thread2.join();
        }
        catch (Exception exception) {
            System.err.println("[MCEL] SOCKS5\u8f6c\u53d1\u9519\u8bef: " + exception.getMessage());
        }
        finally {
            try {
                if (socket != null) {
                    socket.close();
                }
            }
            catch (IOException iOException) {}
            try {
                if (socket2 != null) {
                    socket2.close();
                }
            }
            catch (IOException iOException) {}
        }
    }

    private Thread pipe(InputStream inputStream, OutputStream outputStream, String string) {
        Thread thread = new Thread(() -> {
            byte[] byArray = new byte[8192];
            try {
                int n;
                while ((n = inputStream.read(byArray)) != -1) {
                    outputStream.write(byArray, 0, n);
                    outputStream.flush();
                }
            }
            catch (IOException iOException) {
            }
        }, string);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private void readFully(InputStream inputStream, byte[] byArray) throws IOException {
        int n;
        for (int i = 0; i < byArray.length; i += n) {
            n = inputStream.read(byArray, i, byArray.length - i);
            if (n != -1) continue;
            throw new IOException("SOCKS5 \u8fde\u63a5\u610f\u5916\u5173\u95ed");
        }
    }
}

