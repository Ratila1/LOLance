rootProject.name = "lolance"

include("market-data-service")
project(":market-data-service").projectDir = file("services/market-data-service")

include("hype-news")
project(":hype-news").projectDir = file("services/hype-news")
