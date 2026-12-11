rootProject.name = "lolance"

include("contracts")
project(":contracts").projectDir = file("contracts")

include("hype-news")
project(":hype-news").projectDir = file("services/hype-news")
