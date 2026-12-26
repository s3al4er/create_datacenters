package com.createdatacenters.client.python;

import java.util.List;
import java.util.Map;

/** Bridge between the Python/Lua runtimes and the DCOS machine (filesystem, cwd, env, terminal). */
public interface PyEnv {
    String cwd();

    void setCwd(String path);

    String readFile(String absPath);

    boolean writeFile(String absPath, String content);

    boolean appendFile(String absPath, String content);

    boolean exists(String absPath);

    boolean isFile(String absPath);

    boolean isDir(String absPath);

    boolean mkdir(String absPath, boolean parents);

    boolean remove(String absPath, boolean recursive);

    boolean rmdir(String absPath);

    boolean rename(String src, String dst);

    List<String> listDir(String absPath);

    long fileSize(String absPath);

    String hostname();

    String user();

    String home();

    String getenv(String name);

    void setenv(String name, String value);

    Map<String, String> environ();

    /** Write output chunk (may contain newlines and may not end with one). */
    void write(String text, boolean error);

    /** Flush any partially buffered output line. */
    default void flush() {}

    /** Blocking terminal input for input(); returns null on EOF. */
    default String readLine(String prompt) {
        return null;
    }

    default boolean interactive() {
        return false;
    }

    default String normalize(String path) {
        return path;
    }
}
