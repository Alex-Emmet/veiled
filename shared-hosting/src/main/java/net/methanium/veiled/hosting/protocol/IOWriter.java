package net.methanium.veiled.hosting.protocol;

import java.io.DataOutputStream;
import java.io.IOException;

@FunctionalInterface
public interface IOWriter { void write(DataOutputStream out) throws IOException; }
