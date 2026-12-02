cmake_minimum_required(VERSION 3.22.1)

project("morphe" C)

# Starts the JVM that patches as a process of the patcher service
add_library(process_spawner SHARED
        process_spawner.c)
