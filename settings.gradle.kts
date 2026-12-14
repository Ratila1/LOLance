rootProject.name = "lolance"

include("hype-news")
project(":hype-news").projectDir = file("services/hype-news")

include("crowd-simulator")
project(":crowd-simulator").projectDir = file("services/crowd-simulator")
