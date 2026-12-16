rootProject.name = "lolance"

include("market-data-service")
project(":market-data-service").projectDir = file("services/market-data-service")
include("contracts")
project(":contracts").projectDir = file("contracts")

include("libs:security-starter")
project(":libs:security-starter").projectDir = file("libs/security-starter")

include("hype-news")
project(":hype-news").projectDir = file("services/hype-news")

include("crowd-simulator")
project(":crowd-simulator").projectDir = file("services/crowd-simulator")
include("memeservice")
project(":memeservice").projectDir = file("services/memeservice")
include("services:graphql-bff")
include("services:notification-service")
project(":services:notification-service").projectDir = file("services/notification-service")
