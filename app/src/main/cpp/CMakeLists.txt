cmake_minimum_required(VERSION 3.22.1)

project("morphe" C)

# Starts the JVM that patches as a process of the patcher service
add_library(process_spawner SHARED
        process_spawner.c)

# Redirects apps with the NoMount driver. A program of its own, as only root may talk to the driver,
# named like a library because Android extracts nothing else from an APK
add_executable(libnomount.so
        nomount.c)
